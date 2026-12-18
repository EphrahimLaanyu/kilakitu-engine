package com.nawiri.rentpesa.engine.serviceimpl;


import com.fasterxml.jackson.databind.ObjectMapper;
import com.nawiri.rentpesa.engine.dto.*;
import com.nawiri.rentpesa.engine.entity.PasswordResetToken;
import com.nawiri.rentpesa.engine.entity.Token;
import com.nawiri.rentpesa.engine.entity.TrustedDevice;
import com.nawiri.rentpesa.engine.entity.TokenType;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.exception.EmailNotVerifiedException;
import com.nawiri.rentpesa.engine.exception.EntityExistsException;
import com.nawiri.rentpesa.engine.repository.PasswordResetTokenRepository;
import com.nawiri.rentpesa.engine.repository.TokenRepository;
import com.nawiri.rentpesa.engine.repository.TrustedDeviceRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.security.AttemptLimiter;
import com.nawiri.rentpesa.engine.security.JwtService;
import com.nawiri.rentpesa.engine.utils.Common;
import jakarta.persistence.EntityNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.nawiri.rentpesa.engine.entity.User;
import java.io.IOException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthenticationService {
    private final UserRepository repository;
    private final TokenRepository tokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;
    private final SmsServiceImpl smsService;
    private final ResendEmailService resendEmailService;
    private final GoogleTokenVerifier googleTokenVerifier;
    private final Environment environment;
    private final AttemptLimiter attemptLimiter;
    private final TrustedDeviceRepository trustedDeviceRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    private static final SecureRandom OTP_RANDOM = new SecureRandom();

    /**
     * Master switch for sign-in two-factor.
     *
     * Defaults to off so the backend can be deployed before the storefront,
     * admin and mobile app know how to answer a challenge. Turn it on only once
     * every client that talks to this API has shipped, or their sign-in breaks.
     */
    @org.springframework.beans.factory.annotation.Value("${app.two-factor.enabled:false}")
    private boolean twoFactorEnabled;

    /** How long a device stays trusted before it is challenged again. */
    @org.springframework.beans.factory.annotation.Value("${app.two-factor.trust-days:30}")
    private int trustDays;

    /** Development only. Never enable outside a local run. */
    @org.springframework.beans.factory.annotation.Value("${app.otp.log-codes:false}")
    private boolean logOtpCodes;

    @org.springframework.beans.factory.annotation.Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    @org.springframework.beans.factory.annotation.Value("${app.password-reset.expiration-minutes:15}")
    private int passwordResetExpirationMinutes;

    /** Digits in a verification code. Six is what people expect from an SMS. */
    private static final int OTP_LENGTH = 6;

    /** Wrong guesses allowed before the code is burned and must be resent. */
    private static final int MAX_OTP_ATTEMPTS = 5;

    /** Minimum gap between sending codes to one account. */
    private static final long RESEND_COOLDOWN_MS = 60_000L;

    private static final long OTP_LIFETIME_MS = 10 * 60 * 1000L;

    /** Fits the column the label is stored in, with room to spare. */
    private static final int MAX_DEVICE_LABEL = 120;

    @Transactional
    public RegisterResponse register(RegisterRequest request) {
        String firstname = request.getFirstname() == null ? "" : request.getFirstname().trim();
        String lastname = request.getLastname() == null ? "" : request.getLastname().trim();
        String name = (firstname + " " + lastname).trim();
        String email = request.getEmail() == null ? "" : request.getEmail().trim().toLowerCase(Locale.ROOT);
        String phone = normalizeKenyanPhone(request.getPhone());
        String password = request.getPassword() == null ? "" : request.getPassword();
        if (firstname.length() < 2 || lastname.length() < 2 || !email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            throw new BadRequestException("Enter a valid first name, last name and email address");
        }
        if (!password.equals(request.getCpassword())) {
            throw new BadRequestException("Those passwords do not match");
        }
        if (!isAcceptablePassword(password)) {
            throw new BadRequestException(PASSWORD_RULE);
        }

        Optional<User> u = repository.findByEmail(email);

        if (u.isPresent()){
            throw new EntityExistsException("The email exists");
        }

        User u2 = repository.findByPhone(phone);

        if (u2 != null){
            // Checking out as a guest creates a placeholder account keyed on the
            // phone number. The person it belongs to must be able to claim it,
            // otherwise buying once would lock them out of ever registering.
            if (isUnclaimedGuestAccount(u2)) {
                return claimGuestAccount(u2, firstname, lastname, email, password);
            }
            throw new EntityExistsException("The phone exists");
        }

        String otp = generateSixDigitOtp();
        String paybillRef = Common.randomAlphabetic(5);
        Timestamp now = new Timestamp(System.currentTimeMillis());

        // Public signup ALWAYS assigns Role.USER regardless of any role field in the request.
        var user = User.builder()
                .name(name)
                .firstname(firstname)
                .lastname(lastname)
                .email(email)
                .phone(phone)
                .phoneVerified(false)
                .password(passwordEncoder.encode(password))
                .role(Role.USER)
                .roles(Role.USER.name())
                .otp(passwordEncoder.encode(otp))
                .otpExpiresAt(otpExpiry())
                .otpAttempts(0)
                .otpLastSentAt(now)
                .paybillref(paybillRef)
                .status(-1)
                .datecreated(now)
                .build();
        try {
            repository.save(user);
        } catch (DataIntegrityViolationException duplicate) {
            if (repository.findByEmail(email).isPresent()) {
                throw new EntityExistsException("The email exists");
            }
            if (repository.findByPhone(phone) != null) {
                throw new EntityExistsException("The phone exists");
            }
            throw duplicate;
        }

        logCodeForDevelopment("verification", otp);
        resendEmailService.sendVerificationOtp(email, firstname, otp);

        return RegisterResponse.builder()
                .name(name)
                .firstname(firstname)
                .lastname(lastname)
                .email(email)
                .phone(phone)
                .phoneVerified(false)
                .emailVerificationRequired(true)
                .message("Verification code sent to your email.")
                .build();
    }

    /**
     * Prints a one-time code to the log ONLY when explicitly enabled AND running
     * under the 'dev' or 'local' Spring profile. Never logs raw OTPs in non-dev profiles.
     */
    private void logCodeForDevelopment(String kind, String code) {
        if (!logOtpCodes || environment == null) {
            return;
        }
        boolean devOrLocal = Arrays.stream(environment.getActiveProfiles())
                .anyMatch(p -> "dev".equalsIgnoreCase(p) || "local".equalsIgnoreCase(p));
        if (devOrLocal) {
            log.warn("DEVELOPMENT ONLY - {} code is {} - disable app.otp.log-codes outside local runs", kind, code);
        }
    }

    private String generateSixDigitOtp() {
        return String.valueOf(100_000 + OTP_RANDOM.nextInt(900_000));
    }

    /** True when a code was sent to this account too recently to send another. */
    private boolean withinResendCooldown(Timestamp lastSentAt) {
        return lastSentAt != null
                && System.currentTimeMillis() - lastSentAt.getTime() < RESEND_COOLDOWN_MS;
    }

    /** Seconds left on the resend cooldown, or zero when a code may be sent now. */
    private long secondsUntilResend(Timestamp lastSentAt) {
        if (lastSentAt == null) {
            return 0;
        }
        long elapsed = System.currentTimeMillis() - lastSentAt.getTime();
        long remaining = RESEND_COOLDOWN_MS - elapsed;
        return remaining <= 0 ? 0 : (remaining + 999) / 1000;
    }

    private Timestamp otpExpiry() {
        return new Timestamp(System.currentTimeMillis() + OTP_LIFETIME_MS);
    }

    /**
     * Turns whatever the customer typed into the username Spring Security
     * expects, which is the email address on the account.
     *
     * An unknown number falls through to the address path so the failure looks
     * identical either way, and cannot be used to test which numbers exist.
     */
    /** The one place the password rule is written down, so it cannot drift. */
    /** One answer for a wrong code, an expired code, and a number with no account. */
    /** One answer for an invalid, expired, or already-used reset link. */
    private static final String RESET_LINK_REJECTED =
            "This password reset link is invalid or has expired. Please request a new one.";

    /** Generic confirmation returned by forgotPassword to prevent email enumeration. */
    private static final String FORGOT_PASSWORD_GENERIC_MESSAGE =
            "If an account exists for that email, a reset link has been sent.";

    private static final String PASSWORD_RULE =
            "Use at least 8 characters, including a letter and a number";

    /**
     * Kept deliberately in step with the sign-up form. The two disagreed before:
     * the form accepted six characters and the server demanded eight, so a
     * password could pass validation in the browser and then be refused here.
     */
    private boolean isAcceptablePassword(String password) {
        return password != null
                && password.length() >= 8
                && password.chars().anyMatch(Character::isLetter)
                && password.chars().anyMatch(Character::isDigit);
    }

    private String resolveSignInUsername(String identifier) {
        String digits = identifier.replaceAll("[^0-9]", "");
        boolean looksLikePhone = !identifier.contains("@")
                && digits.length() >= 9
                && digits.length() <= 12;

        if (looksLikePhone) {
            try {
                User byPhone = repository.findByPhone(normalizeKenyanPhone(identifier));
                if (byPhone != null && byPhone.getEmail() != null) {
                    return byPhone.getEmail().toLowerCase().trim();
                }
            } catch (BadRequestException ignored) {
                // Not a valid Kenyan number; fall through and try it as an address.
            }
        }

        return identifier.toLowerCase();
    }

    /**
     * A placeholder account created by guest checkout: never verified, and its
     * email column holds the phone number rather than a real address. A person
     * who registered normally always has an address containing '@'.
     */
    private boolean isUnclaimedGuestAccount(User user) {
        if (user.getStatus() != -1) {
            return false;
        }
        if (user.getEmail() == null || !user.getEmail().contains("@")) {
            return true;
        }
        // Someone registered with this number but never proved they own it (the
        // code went to this phone and was never entered). Without this, anyone
        // could type a stranger's number at sign-up and lock the real owner out
        // of registering for good. After a day the number is free to claim again.
        return user.getOtpExpiresAt() != null
                && user.getOtpExpiresAt().getTime() < System.currentTimeMillis() - 24L * 60 * 60 * 1000;
    }

    /**
     * Turns a guest placeholder into a real account, keeping its id so every
     * order already placed against that phone number stays attached to it.
     */
    private RegisterResponse claimGuestAccount(User guest, String firstname, String lastname, String email, String password) {
        String otp = generateSixDigitOtp();
        String name = (firstname + " " + lastname).trim();
        guest.setName(name);
        guest.setFirstname(firstname);
        guest.setLastname(lastname);
        guest.setEmail(email);
        guest.setPassword(passwordEncoder.encode(password));
        guest.setRole(Role.USER);
        guest.setRoles(Role.USER.name());
        guest.setOtp(passwordEncoder.encode(otp));
        guest.setOtpExpiresAt(otpExpiry());
        guest.setOtpAttempts(0);
        guest.setOtpLastSentAt(new Timestamp(System.currentTimeMillis()));
        guest.setStatus(-1);
        if (guest.getPaybillref() == null || guest.getPaybillref().isBlank()) {
            guest.setPaybillref(Common.randomAlphabetic(5));
        }
        User savedGuest = repository.save(guest);
        log.info("Guest account {} claimed during registration; awaiting email verification", savedGuest.getId());

        logCodeForDevelopment("verification", otp);
        resendEmailService.sendVerificationOtp(email, firstname, otp);

        return RegisterResponse.builder()
                .name(name)
                .firstname(firstname)
                .lastname(lastname)
                .email(email)
                .phone(savedGuest.getPhone())
                .phoneVerified(savedGuest.getPhoneVerified())
                .emailVerificationRequired(true)
                .message("Verification code sent to your email.")
                .build();
    }

    public AuthenticationResponse verifyEmail(VerifyEmailRequest request) {
        if (request.getEmail() == null || request.getOtp() == null) {
            throw new BadRequestException("Email and verification code are required");
        }
        Optional<User> u = repository.findByEmail(request.getEmail().trim().toLowerCase());
        if (u.isEmpty()){
            throw new EntityExistsException("The email OTP combination is not available");
        }

        var user = u.get();

        String limiterKey = "verify:" + user.getId();
        if (attemptLimiter.isBlocked(limiterKey)) {
            long minutes = attemptLimiter.minutesRemaining(limiterKey);
            throw new BadRequestException("Too many attempts. Try again in "
                    + minutes + (minutes == 1 ? " minute." : " minutes."));
        }

        if (user.getOtp() == null || user.getOtpExpiresAt() == null) {
            throw new BadRequestException("Request a new verification code");
        }

        if (user.getOtpExpiresAt().before(new Timestamp(System.currentTimeMillis()))) {
            throw new BadRequestException("That code has expired. Request a new one.");
        }

        // A six digit code is only a million guesses. Without a cap, an
        // unauthenticated caller could work through them inside the code's
        // lifetime, so a burned code has to be resent rather than retried.
        int attempts = user.getOtpAttempts() == null ? 0 : user.getOtpAttempts();
        if (attempts >= MAX_OTP_ATTEMPTS) {
            throw new BadRequestException("Too many incorrect codes. Request a new one.");
        }

        if (!passwordEncoder.matches(request.getOtp().trim(), user.getOtp())) {
            attemptLimiter.recordFailure(limiterKey);
            user.setOtpAttempts(attempts + 1);
            if (attempts + 1 >= MAX_OTP_ATTEMPTS) {
                user.setOtp(null);
                user.setOtpExpiresAt(null);
                log.warn("Verification code for account {} burned after {} wrong attempts",
                        user.getId(), MAX_OTP_ATTEMPTS);
            }
            repository.save(user);
            throw new EntityNotFoundException("The OTP is incorrect");
        }

        attemptLimiter.recordSuccess(limiterKey);
        user.setStatus(1);
        user.setOtp(null);
        user.setOtpExpiresAt(null);
        user.setOtpAttempts(0);
        repository.save(user);
        var jwtToken = jwtService.generateToken(user);
        var refreshToken = jwtService.generateRefreshToken(user);

        // Verifying an email signs the customer straight in, so it issues a
        // session exactly as authenticate() does - both tokens recorded
        // against one id, so signing out ends both. This path previously
        // stored only the access token, which is the same hole issueSession
        // closes; it is spelled out here rather than delegating because this
        // one returns the freshly verified user and no device token.
        String sessionId = UUID.randomUUID().toString().replace("-", "");
        keepRecentSessions(u.get());
        saveSession(u.get(), jwtToken, refreshToken, sessionId);

        return AuthenticationResponse.builder()
                .accessToken(jwtToken)
                .refreshToken(refreshToken)
                .user(user)
                .build();
    }

    /**
     * Issues a fresh verification code.
     *
     * Always reports success. Reporting "the user does not exist" turned this
     * public endpoint into a way to test whether an address had an account.
     * The throttle matters just as much: every call replaces the live code, so
     * without it anyone could stop a real customer from ever verifying, while
     * spending your SMS credit doing it.
     */
    @Transactional
    public String resendCode(String email) {
        String normalisedEmail = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        Optional<User> user = repository.findByEmail(normalisedEmail);

        if (user.isEmpty()) {
            log.info("Verification code requested for an address with no account");
            return "success";
        }

        var u = user.get();

        if (u.getStatus() == 1) {
            log.info("Verification code requested for account {} which is already verified", u.getId());
            return "success";
        }

        if (withinResendCooldown(u.getOtpLastSentAt())) {
            long wait = secondsUntilResend(u.getOtpLastSentAt());
            throw new BadRequestException("Please wait " + wait + (wait == 1 ? " second" : " seconds")
                    + " before requesting another verification code.");
        }

        String otp = generateSixDigitOtp();
        u.setOtp(passwordEncoder.encode(otp));
        u.setOtpExpiresAt(otpExpiry());
        u.setOtpAttempts(0);
        u.setOtpLastSentAt(new Timestamp(System.currentTimeMillis()));
        repository.save(u);

        logCodeForDevelopment("verification", otp);
        resendEmailService.sendVerificationOtp(normalisedEmail, u.getFirstname(), otp);
        return "success";
    }
    /**
     * Signs a customer in with either their email address or their phone number.
     *
     * Most people here remember the number they pay with far better than the
     * address they typed once at signup, and being forced to recall the email
     * was a real reason accounts went unused.
     *
     * Attempts are counted so a password cannot simply be guessed at speed.
     */
    public AuthenticationResponse authenticate(AuthenticationRequest request) {
        if (request.getEmail() == null || request.getPassword() == null) {
            throw new BadRequestException("Enter your email or phone number and your password");
        }

        String identifier = request.getEmail().trim();
        if (identifier.isEmpty()) {
            throw new BadRequestException("Enter your email or phone number and your password");
        }

        String username = resolveSignInUsername(identifier);
        // Counted against the account as well as the text typed. Every way of
        // writing one phone number (0712..., 254712..., +254 712 ..., 07-12-...)
        // resolves to the same account, and each used to get its own fresh set
        // of attempts, so a password could be guessed without ever being locked out.
        String accountKey = "account:" + String.valueOf(username).trim().toLowerCase(java.util.Locale.ROOT);

        for (String key : new String[]{identifier, accountKey}) {
            if (attemptLimiter.isBlocked(key)) {
                long minutes = attemptLimiter.minutesRemaining(key);
                throw new BadRequestException("Too many sign in attempts. Try again in "
                        + minutes + (minutes == 1 ? " minute." : " minutes."));
            }
        }

        String rawPassword = request.getPassword().trim();
        try {
            authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(username, rawPassword)
            );
        } catch (DisabledException disabled) {
            // Verify password before telling the caller their email is unverified, so
            // wrong-password guesses never reveal whether an account exists.
            Optional<User> pendingUser = repository.findByEmail(username);
            if (pendingUser.isPresent()
                    && pendingUser.get().getStatus() == -1
                    && passwordEncoder.matches(rawPassword, pendingUser.get().getPassword())) {
                attemptLimiter.recordSuccess(identifier);
                attemptLimiter.recordSuccess(accountKey);
                throw new EmailNotVerifiedException(
                        "Please verify your email address before signing in.",
                        pendingUser.get().getEmail()
                );
            }
            attemptLimiter.recordFailure(identifier);
            attemptLimiter.recordFailure(accountKey);
            throw new com.nawiri.rentpesa.engine.exception.BadCredentialsException(
                    "Wrong email, phone number or password. Check and try again.", disabled);
        } catch (org.springframework.security.core.AuthenticationException exception) {
            attemptLimiter.recordFailure(identifier);
            attemptLimiter.recordFailure(accountKey);
            throw new com.nawiri.rentpesa.engine.exception.BadCredentialsException(
                    "Wrong email, phone number or password. Check and try again.", exception);
        }

        attemptLimiter.recordSuccess(identifier);
        attemptLimiter.recordSuccess(accountKey);
        // A bare orElseThrow() here would throw NoSuchElementException, which no
        // handler covers (a 500), on the vanishingly rare race where the account
        // is deleted between authenticationManager.authenticate() succeeding and
        // this lookup. Same handled message as a normal wrong-credentials reply.
        var user = repository.findByEmail(username)
                .orElseThrow(() -> new com.nawiri.rentpesa.engine.exception.BadCredentialsException(
                        "Wrong email, phone number or password. Check and try again."));

        // Password authenticated cleanly; issue tokens immediately without an OTP challenge.
        return issueSession(user, null);
    }

    /**
     * Authenticates or provisions a user from a server-verified Google ID token
     * and returns the same JWT AuthenticationResponse as /auth/authenticate.
     */
    public AuthenticationResponse authenticateWithGoogle(GoogleAuthRequest request) {
        GoogleTokenVerifier.GoogleUserInfo googleUser =
                googleTokenVerifier.verify(request == null ? null : request.resolvedToken());

        String email = googleUser.email();
        Optional<User> existing = repository.findByEmail(email);

        User user;
        if (existing.isPresent()) {
            user = existing.get();
            enforceExistingAccountEligibilityForGoogleSignIn(user);
            boolean changed = false;
            if ((user.getFirstname() == null || user.getFirstname().isBlank())
                    && !googleUser.firstName().isBlank()) {
                user.setFirstname(googleUser.firstName());
                changed = true;
            }
            if ((user.getLastname() == null || user.getLastname().isBlank())
                    && !googleUser.lastName().isBlank()) {
                user.setLastname(googleUser.lastName());
                changed = true;
            }
            if ((user.getName() == null || user.getName().isBlank())
                    && !googleUser.fullName().isBlank()) {
                user.setName(googleUser.fullName());
                changed = true;
            }
            if (changed) {
                user = repository.save(user);
            }
        } else {
            byte[] randomBytes = new byte[32];
            OTP_RANDOM.nextBytes(randomBytes);
            String randomPassword = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
            Timestamp now = new Timestamp(System.currentTimeMillis());

            User newUser = User.builder()
                    .name(googleUser.fullName())
                    .firstname(googleUser.firstName())
                    .lastname(googleUser.lastName())
                    .email(email)
                    .phone(null)
                    .phoneVerified(false)
                    .password(passwordEncoder.encode(randomPassword))
                    .role(Role.USER)
                    .roles(Role.USER.name())
                    .lipamdogomdogo(0)
                    .paybillref(Common.randomAlphabetic(5))
                    .otpAttempts(0)
                    .status(1)
                    .datecreated(now)
                    .build();

            try {
                user = repository.save(newUser);
                log.info("Provisioned new user account {} via Google Sign-In", user.getId());
            } catch (DataIntegrityViolationException duplicate) {
                user = repository.findByEmail(email).orElseThrow(() -> duplicate);
                enforceExistingAccountEligibilityForGoogleSignIn(user);
            }
        }

        return issueSession(user, null);
    }

    /**
     * Explicit account-linking policy for Google Sign-In when an email already exists:
     * - Active/verified accounts (status == 1): link and sign in without altering role or order history.
     * - Pending unverified Role.USER signups (status == -1 with active OTP): refuse with
     *   EmailNotVerifiedException (403, emailVerificationRequired=true) rather than silently
     *   activating an unverified password-registered account (prevents account pre-hijacking).
     * - Suspended/deleted accounts (any other non-active status, or deactivated staff): refuse
     *   explicitly with AccessDeniedException (403) rather than silently re-enabling them.
     */
    private void enforceExistingAccountEligibilityForGoogleSignIn(User user) {
        if (user.getStatus() == 1) {
            return;
        }
        boolean pendingUserEmailVerification = user.getStatus() == -1
                && user.getRole() == Role.USER
                && user.getOtp() != null
                && !user.getOtp().isBlank()
                && user.getOtpExpiresAt() != null;
        if (pendingUserEmailVerification) {
            log.info("Google Sign-In paused for unverified account {}: email verification required", user.getId());
            throw new EmailNotVerifiedException(
                    "Please verify your email address before signing in with Google.",
                    user.getEmail()
            );
        }
        log.warn("Google Sign-In refused for inactive/suspended account {} (status={})", user.getId(), user.getStatus());
        throw new AccessDeniedException("This account is disabled or suspended. Please contact support.");
    }

    /** Builds the signed-in response, optionally handing back a new device token. */
    private AuthenticationResponse issueSession(User user, String deviceToken) {
        var jwtToken = jwtService.generateToken(user);
        var refreshToken = jwtService.generateRefreshToken(user);

        // One id for both tokens. The refresh token used to be handed to the
        // client and stored nowhere, so signing out had nothing to revoke and
        // it kept minting sessions for its full seven days - on the shared
        // computer the sign-out was for. Storing it against the same session
        // means LogoutService can end both at once.
        String sessionId = UUID.randomUUID().toString().replace("-", "");

        keepRecentSessions(user);
        saveSession(user, jwtToken, refreshToken, sessionId);

        return AuthenticationResponse.builder()
                .accessToken(jwtToken)
                .refreshToken(refreshToken)
                .user(user)
                .deviceToken(deviceToken)
                .build();
    }

    /**
     * Sends a sign-in code to the registered number and returns a challenge
     * rather than a token. Deliberately carries no account detail beyond a
     * masked destination.
     */
    private AuthenticationResponse startLoginChallenge(User user) {
        deliverLoginCode(user);

        return AuthenticationResponse.builder()
                .twoFactorRequired(true)
                .sentTo(maskPhone(user.getPhone()))
                .challenge(jwtService.generateToken(user))
                .retryAfterSeconds(secondsUntilResend(user.getLogincodeLastSentAt()))
                .build();
    }

    /**
     * Writes a fresh sign-in code and sends it, unless one went out moments ago.
     * Staying quiet inside the cooldown is deliberate: the caller still gets a
     * normal answer, so a slow SMS never looks like a broken sign-in.
     */
    private void deliverLoginCode(User user) {
        if (withinResendCooldown(user.getLogincodeLastSentAt())) {
            log.info("Sign in code for account {} requested inside the cooldown", user.getId());
            return;
        }

        String code = Common.randomNumeric(OTP_LENGTH);
        user.setLogincode(passwordEncoder.encode(code));
        user.setLogincodeExpiresAt(otpExpiry());
        user.setLogincodeAttempts(0);
        user.setLogincodeLastSentAt(new Timestamp(System.currentTimeMillis()));
        repository.save(user);

        String message = "Your KilaKitu sign in code is " + code
                + ". It expires in 10 minutes. If you did not try to sign in, change your password.";
        logCodeForDevelopment("sign in", code);

        String msisdn = user.getPhone();
        String email = user.getEmail();
        CompletableFuture.runAsync(() -> smsService.sendSms(msisdn, message))
                .exceptionally(exception -> {
                    log.error("Sign in code SMS failed for account {}", user.getId(), exception);
                    return null;
                });

        if (email != null && email.contains("@")) {
            resendEmailService.sendVerificationOtp(email, user.getFirstname(), code);
        }
    }

    /**
     * Sends the sign-in code again for a challenge already in flight.
     *
     * The challenge is the only thing accepted here, so this cannot be used to
     * make KilaKitu text a number the caller merely guessed: it has to have
     * passed the password step first. The cooldown then caps how often.
     */
    public AuthenticationResponse resendLoginCode(ResendLoginCodeRequest request) {
        if (request == null || request.getChallenge() == null) {
            throw new BadRequestException("That sign in attempt has expired. Please start again.");
        }

        String username;
        try {
            username = jwtService.extractUsername(request.getChallenge());
        } catch (Exception exception) {
            // Logged at debug, not error: an expired/garbled challenge token is
            // routine (the user waited too long), but worth being able to tell
            // apart from a real JwtService bug if this message starts spiking.
            log.debug("resendLoginCode: challenge token could not be read: {}", exception.getMessage());
            throw new BadRequestException("That sign in attempt has expired. Please start again.");
        }

        User user = repository.findByEmail(username)
                .orElseThrow(() -> new BadRequestException("That sign in attempt has expired. Please start again."));

        deliverLoginCode(user);

        return AuthenticationResponse.builder()
                .twoFactorRequired(true)
                .sentTo(maskPhone(user.getPhone()))
                .retryAfterSeconds(secondsUntilResend(user.getLogincodeLastSentAt()))
                .build();
    }

    /**
     * Second step of sign-in. Only here is a session actually issued.
     */
    public AuthenticationResponse verifyLogin(VerifyLoginRequest request) {
        if (request == null || request.getChallenge() == null || request.getCode() == null) {
            throw new BadRequestException("Enter the code we sent you");
        }

        String username;
        try {
            username = jwtService.extractUsername(request.getChallenge());
        } catch (Exception exception) {
            // Same reasoning as resendLoginCode: routine on an expired challenge,
            // logged at debug so a real parsing bug is still visible if it spikes.
            log.debug("verifyLogin: challenge token could not be read: {}", exception.getMessage());
            throw new BadRequestException("That sign in attempt has expired. Please start again.");
        }

        User user = repository.findByEmail(username)
                .orElseThrow(() -> new BadRequestException("That sign in attempt has expired. Please start again."));

        String limiterKey = "login:" + user.getId();
        if (attemptLimiter.isBlocked(limiterKey)) {
            long minutes = attemptLimiter.minutesRemaining(limiterKey);
            throw new BadRequestException("Too many attempts. Try again in "
                    + minutes + (minutes == 1 ? " minute." : " minutes."));
        }

        if (user.getLogincode() == null || user.getLogincodeExpiresAt() == null) {
            throw new BadRequestException("Request a new sign in code");
        }
        if (user.getLogincodeExpiresAt().before(new Timestamp(System.currentTimeMillis()))) {
            throw new BadRequestException("That code has expired. Please sign in again.");
        }

        int attempts = user.getLogincodeAttempts() == null ? 0 : user.getLogincodeAttempts();
        if (attempts >= MAX_OTP_ATTEMPTS) {
            throw new BadRequestException("Too many incorrect codes. Please sign in again.");
        }

        if (!passwordEncoder.matches(request.getCode().trim(), user.getLogincode())) {
            attemptLimiter.recordFailure(limiterKey);
            user.setLogincodeAttempts(attempts + 1);
            if (attempts + 1 >= MAX_OTP_ATTEMPTS) {
                user.setLogincode(null);
                user.setLogincodeExpiresAt(null);
                log.warn("Sign in code for account {} burned after {} wrong attempts", user.getId(), MAX_OTP_ATTEMPTS);
            }
            repository.save(user);
            throw new BadRequestException("That code is not correct");
        }

        attemptLimiter.recordSuccess(limiterKey);
        user.setLogincode(null);
        user.setLogincodeExpiresAt(null);
        user.setLogincodeAttempts(0);
        repository.save(user);

        String deviceToken = request.isRememberDevice()
                ? trustThisDevice(user, request.getDeviceLabel())
                : null;

        return issueSession(user, deviceToken);
    }

    /** True when the client presented a token we issued and have not expired. */
    private boolean isTrustedDevice(User user, String deviceToken) {
        if (deviceToken == null || deviceToken.isBlank()) {
            return false;
        }

        TrustedDevice device = trustedDeviceRepository.findByTokenhash(hashToken(deviceToken));
        if (device == null || device.getUserfk() != user.getId()) {
            return false;
        }

        Timestamp now = new Timestamp(System.currentTimeMillis());
        if (device.getExpiresat() != null && device.getExpiresat().before(now)) {
            trustedDeviceRepository.delete(device);
            return false;
        }

        device.setLastusedat(now);
        trustedDeviceRepository.save(device);
        return true;
    }

    /** Issues a fresh device token and records its hash. */
    private String trustThisDevice(User user, String label) {
        byte[] raw = new byte[32];
        new java.security.SecureRandom().nextBytes(raw);
        String token = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(raw);

        Timestamp now = new Timestamp(System.currentTimeMillis());
        trustedDeviceRepository.save(TrustedDevice.builder()
                .userfk(user.getId())
                .tokenhash(hashToken(token))
                .label(safeDeviceLabel(label))
                .createdat(now)
                .lastusedat(now)
                .expiresat(new Timestamp(now.getTime() + trustDays * 24L * 60 * 60 * 1000))
                .build());

        log.info("Account {} trusted a new device for {} days", user.getId(), trustDays);
        return token;
    }

    /**
     * The label comes from the client, and the column holds 255 characters. A
     * longer one would fail the insert after the code had already been spent,
     * costing the customer their sign-in over a cosmetic field.
     */
    private String safeDeviceLabel(String label) {
        if (label == null || label.isBlank()) {
            return "Unknown device";
        }
        String trimmed = label.trim();
        return trimmed.length() > MAX_DEVICE_LABEL ? trimmed.substring(0, MAX_DEVICE_LABEL) : trimmed;
    }

    private String hashToken(String token) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(digest.digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    /** "0712345678" becomes "07** *** 678" so the screen can hint without exposing. */
    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 4) {
            return "your registered number";
        }
        return "the number ending " + phone.substring(phone.length() - 4);
    }

    /**
     * Stores both tokens of a new sign-in, or neither.
     *
     * They used to be two separate saves. When the second failed - a refresh
     * token too long for its column did exactly that - the access token was
     * already stored: a live session the customer never received, counted
     * against their device limit, pushing out a real one. saveAll runs in one
     * transaction.
     */
    private void saveSession(User user, String accessToken, String refreshToken, String sessionId) {
        tokenRepository.saveAll(java.util.List.of(
                buildToken(user, accessToken, TokenType.BEARER, sessionId),
                buildToken(user, refreshToken, TokenType.REFRESH, sessionId)));
    }

    private void saveUserToken(User user, String jwtToken, TokenType type, String sessionId) {
        tokenRepository.save(buildToken(user, jwtToken, type, sessionId));
    }

    private Token buildToken(User user, String jwtToken, TokenType type, String sessionId) {
        return Token.builder()
                .user(user)
                .token(jwtToken)
                .tokentype(type)
                .expired(false)
                .revoked(false)
                .sessionid(sessionId)
                .build();
    }

    /** Sessions one account may hold at once (phone, laptop, app, a couple more). */
    private static final int MAX_SESSIONS = 5;

    /**
     * Signing in used to revoke every other session, so an admin signing in on
     * a phone was thrown out on the laptop, and a shopper using the app lost
     * their web session mid-checkout. Now the newest few stay valid; older ones
     * are revoked. A password reset still revokes everything.
     *
     * Counts SESSIONS, not token rows. A sign-in writes two rows now (access
     * and refresh), so counting rows would quietly have halved how many
     * devices a customer could stay signed in on.
     */
    private void keepRecentSessions(User user) {
        var liveSessions = tokenRepository.findLiveSessionIdsNewestFirst(user.getId());
        var staleSessions = liveSessions.stream().skip(MAX_SESSIONS - 1).toList();
        if (staleSessions.isEmpty()) {
            return;
        }
        for (String sessionId : staleSessions) {
            revokeSession(sessionId, "making room for a new sign-in");
        }
    }

    /**
     * Ends one session: both the access token and the refresh token issued
     * with it. This is what makes signing out on a shared computer mean
     * something.
     */
    private void revokeSession(String sessionId, String why) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        var rows = tokenRepository.findAllBySessionid(sessionId);
        if (rows.isEmpty()) {
            return;
        }
        rows.forEach(token -> {
            token.setExpired(true);
            token.setRevoked(true);
        });
        tokenRepository.saveAll(rows);
        log.info("Revoked session {} ({} token(s)): {}", sessionId, rows.size(), why);
    }

    private void revokeAllUserTokens(User user) {
        tokenRepository.lockAllUserRefreshTokens(user.getId());
        int revoked = tokenRepository.revokeAllByUserId(user.getId());
        if (revoked > 0) {
            log.info("Revoked {} active token(s) for account {}", revoked, user.getId());
        }
    }

    public void refreshToken(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {
        final String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            // This used to `return` with nothing written, so the caller got
            // HTTP 200 and an empty body and could not tell a dead session
            // from a broken server. Say which it is.
            refuseRefresh(response, "Send your refresh token as a bearer token.");
            return;
        }

        final String refreshToken = authHeader.substring(7).trim();
        if (refreshToken.isEmpty()) {
            refuseRefresh(response, "Send your refresh token as a bearer token.");
            return;
        }

        // Only a token minted as a refresh token. Previously any valid JWT was
        // accepted here, including an access token and the pre-verification
        // two-factor challenge token.
        if (!jwtService.isRefreshToken(refreshToken)) {
            log.warn("Refresh refused: the token presented is not a refresh token");
            refuseRefresh(response, "Please sign in again.");
            return;
        }

        final String userEmail;
        try {
            userEmail = jwtService.extractUsername(refreshToken);
        } catch (Exception unreadable) {
            log.debug("Refresh refused: token could not be read: {}", unreadable.getMessage());
            refuseRefresh(response, "Please sign in again.");
            return;
        }

        // A bare orElseThrow() used to throw NoSuchElementException here, which
        // no handler covers, so a token for a deleted account answered 500.
        String normalizedEmail = userEmail == null ? null : userEmail.trim().toLowerCase(Locale.ROOT);
        var user = normalizedEmail == null ? null : this.repository.findByEmail(normalizedEmail).orElse(null);
        boolean tokenValidForUser = false;
        if (user != null && user.isEnabled()) {
            try {
                tokenValidForUser = jwtService.isTokenValid(refreshToken, user);
            } catch (Exception invalid) {
                log.debug("Refresh refused: token validation failed: {}", invalid.getMessage());
            }
        }
        if (user == null || !tokenValidForUser) {
            refuseRefresh(response, "Please sign in again.");
            return;
        }

        // THE CHECK THAT MAKES SIGNING OUT MEAN SOMETHING.
        //
        // The refresh token must be a row in tbl_token that is still live.
        // Signing out revokes every row sharing that row's sessionid, so a
        // refresh token taken from a shared computer stops working the moment
        // that session is signed out - not seven days later when its JWT
        // happens to expire.
        //
        // An earlier version of this only checked that the account had SOME
        // live session, which let a stolen refresh token keep working as long
        // as the owner was still signed in anywhere else. This is per session.
        var stored = tokenRepository.findByToken(refreshToken).orElse(null);
        if (stored == null) {
            // Either never issued by us, or issued before V11 when refresh
            // tokens were not stored. Both mean: sign in again, once.
            log.warn("Refresh refused for account {}: that refresh token is not on record", user.getId());
            refuseRefresh(response, "Please sign in again.");
            return;
        }
        if (stored.getTokentype() != TokenType.REFRESH) {
            log.warn("Refresh refused for account {}: a {} token was presented as a refresh token",
                     user.getId(), stored.getTokentype());
            refuseRefresh(response, "Please sign in again.");
            return;
        }
        if (stored.isRevoked() || stored.isExpired()) {
            log.warn("Refresh refused for account {}: that session was signed out", user.getId());
            refuseRefresh(response, "You have been signed out. Please sign in again.");
            return;
        }
        if (stored.getUser() == null || stored.getUser().getId() != user.getId()) {
            // The subject claim and the stored owner disagree, which should be
            // impossible. Refuse rather than reason about it.
            log.error("Refresh refused: token {} is recorded against a different account than its subject claims",
                      stored.getId());
            refuseRefresh(response, "Please sign in again.");
            return;
        }

        final String sessionId = stored.getSessionid();
        if (sessionId == null || sessionId.isBlank()) {
            refuseRefresh(response, "Please sign in again.");
            return;
        }

        var accessToken = jwtService.generateToken(user);

        // Check-and-issue under the session lock that sign-out also takes, so
        // the two cannot interleave. The checks above read an entity loaded
        // before the lock; this one reads the row as it is now. Sign-out first
        // -> this sees the row revoked and refuses. Refresh first -> sign-out
        // waits for the lock and then revokes the new access token too.
        //
        // The old access token for this session is retired as the new one is
        // issued, so a refresh does not leave a trail of live access tokens.
        Boolean issued = transactionTemplate.execute(status -> {
            tokenRepository.lockSession(sessionId);
            if (tokenRepository.countLiveById(stored.getId()) == 0) {
                return false;
            }
            tokenRepository.revokeLiveInSession(sessionId, TokenType.BEARER);
            saveUserToken(user, accessToken, TokenType.BEARER, sessionId);
            return true;
        });
        if (!Boolean.TRUE.equals(issued)) {
            log.warn("Refresh refused for account {}: the session was signed out during the refresh", user.getId());
            refuseRefresh(response, "You have been signed out. Please sign in again.");
            return;
        }

        // The refresh token is deliberately NOT rotated. Rotating it means a
        // client that loses the response - a dropped mobile connection at the
        // wrong moment - is signed out with no way back, and this endpoint has
        // no client today to coordinate that with. The session is still
        // revocable, which is what was missing.
        var authResponse = AuthenticationResponse.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .build();
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader("Pragma", "no-cache");
        response.setContentType("application/json");
        new ObjectMapper().writeValue(response.getOutputStream(), authResponse);
    }

    /** One refusal shape, so a client never has to guess why a refresh failed. */
    private void refuseRefresh(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader("Pragma", "no-cache");
        response.setContentType("application/json");
        new ObjectMapper().writeValue(response.getOutputStream(),
                java.util.Map.of(
                        "httpStatus", "UNAUTHORIZED",
                        "status", HttpServletResponse.SC_UNAUTHORIZED,
                        "message", message
                ));
    }

    /**
     * Changes the password of somebody who is already signed in and knows their
     * current one.
     *
     * Until now the only way to change a password was the forgotten-password
     * flow: ask for an SMS code and type it back. That works, but it means
     * anyone who simply wants a stronger password has to pretend they have lost
     * the old one, and it sends a text for no reason.
     *
     * The old password is required. Without that check, anyone who finds an
     * unlocked laptop with the admin open can lock the owner out of their own
     * shop in two clicks.
     */
    @Transactional
    public BasicResponse changePassword(User user, String oldPassword,
                                        String newPassword, String confirmPassword) {
        User current = repository.findById(user.getId())
                .orElseThrow(() -> new BadRequestException("Sign in again"));

        if (oldPassword == null || !passwordEncoder.matches(oldPassword, current.getPassword())) {
            log.warn("Password change refused for account {}: current password wrong", current.getId());
            return BasicResponse.builder()
                    .message("Your current password is not right").status(-1).build();
        }
        if (newPassword == null || !newPassword.equals(confirmPassword)) {
            return BasicResponse.builder()
                    .message("Those passwords do not match").status(-1).build();
        }
        if (!isAcceptablePassword(newPassword)) {
            return BasicResponse.builder().message(PASSWORD_RULE).status(-1).build();
        }
        if (passwordEncoder.matches(newPassword, current.getPassword())) {
            return BasicResponse.builder()
                    .message("That is the password you already have").status(-1).build();
        }

        current.setPassword(passwordEncoder.encode(newPassword));
        current.setOtpforgotpassword(null);
        current.setOtpForgotPasswordExpiresAt(null);
        current.setOtpForgotPasswordAttempts(0);
        repository.save(current);

        // Invalidate any pending password reset links and every active session.
        passwordResetTokenRepository.deleteUnusedByUserId(current.getId());
        revokeAllUserTokens(current);
        forgetTrustedDevices(current);

        String msisdn = current.getPhone();
        if (msisdn != null && !msisdn.isBlank()) {
            CompletableFuture.runAsync(() -> smsService.sendSms(msisdn,
                            "Your KilaKitu password was changed. If this was not you, contact us immediately."))
                    .exceptionally(exception -> {
                        log.error("Password change notice could not be sent", exception);
                        return null;
                    });
        }
        log.info("Password changed for account {}", current.getId());
        return BasicResponse.builder()
                .message("Password changed. Sign in again with the new one.").status(0).build();
    }

    /**
     * Starts a password reset by emailing a cryptographically random, single-use
     * reset link via Resend.
     *
     * Always returns the exact same generic 200 OK message regardless of whether
     * an account exists or is active, preventing email enumeration.
     */
    public BasicResponse forgotPassword(String identifier) {
        if (identifier == null || identifier.isBlank()) {
            throw new BadRequestException("Enter your email address");
        }

        User user = resolveUserForPasswordReset(identifier);

        if (user != null && user.isEnabled() && user.getEmail() != null && user.getEmail().contains("@")) {
            String limiterKey = "forgot:" + user.getId();
            if (!attemptLimiter.isBlocked(limiterKey)) {
                int ttlMinutes = effectivePasswordResetExpirationMinutes();
                String rawToken = generatePasswordResetToken();
                String tokenHash = hashToken(rawToken);
                Timestamp now = new Timestamp(System.currentTimeMillis());
                Timestamp expiresAt = new Timestamp(now.getTime() + ttlMinutes * 60_000L);
                int userId = user.getId();

                transactionTemplate.executeWithoutResult(status -> {
                    User managed = repository.findById(userId).orElse(null);
                    if (managed == null || !managed.isEnabled()) {
                        return;
                    }
                    passwordResetTokenRepository.deleteUnusedByUserId(userId);
                    passwordResetTokenRepository.save(PasswordResetToken.builder()
                            .user(managed)
                            .tokenHash(tokenHash)
                            .createdAt(now)
                            .expiresAt(expiresAt)
                            .usedAt(null)
                            .build());
                    managed.setOtpforgotpassword(null);
                    managed.setOtpForgotPasswordExpiresAt(null);
                    managed.setOtpForgotPasswordAttempts(0);
                    managed.setOtpForgotPasswordLastSentAt(now);
                    repository.save(managed);
                });

                String resetLink = buildPasswordResetLink(rawToken);
                try {
                    resendEmailService.sendPasswordResetLink(user.getEmail(), user.getFirstname(), resetLink, ttlMinutes);
                    log.info("Issued password reset link for account {} (expires in {} min)", userId, ttlMinutes);
                } catch (Exception exception) {
                    log.error("Failed to send password reset email for account {}: {}", userId, exception.getMessage());
                    transactionTemplate.executeWithoutResult(status ->
                            passwordResetTokenRepository.deleteUnusedByUserId(userId));
                }
            } else {
                log.info("Password reset request throttled for account {}", user.getId());
            }
        }

        return BasicResponse.builder()
                .message(FORGOT_PASSWORD_GENERIC_MESSAGE)
                .status(0)
                .build();
    }

    /**
     * Non-destructive check for the reset-password page to confirm a link is
     * still valid before showing the new-password form. Never consumes the token.
     */
    @Transactional(readOnly = true)
    public ResetTokenValidationResponse validatePasswordResetToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return ResetTokenValidationResponse.builder().valid(false).build();
        }
        String tokenHash = hashToken(rawToken.trim());
        Timestamp now = new Timestamp(System.currentTimeMillis());
        boolean valid = passwordResetTokenRepository.findWithUserByTokenHash(tokenHash)
                .filter(t -> t.getUsedAt() == null)
                .filter(t -> t.getExpiresAt() != null && t.getExpiresAt().after(now))
                .filter(t -> t.getUser() != null && t.getUser().isEnabled())
                .isPresent();
        return ResetTokenValidationResponse.builder().valid(valid).build();
    }

    /**
     * Consumes a single-use password reset token atomically, sets the new BCrypt
     * password, and revokes all active access and refresh tokens for the account.
     */
    @Transactional
    public BasicResponse resetPassword(ResetPasswordRequest request) {
        if (request == null || request.getToken() == null || request.getToken().isBlank()) {
            throw new BadRequestException(RESET_LINK_REJECTED);
        }
        String newPassword = request.getNewPassword();
        String confirmPassword = request.getConfirmPassword();
        if (newPassword == null || !newPassword.equals(confirmPassword)) {
            throw new BadRequestException("Those passwords do not match");
        }
        if (!isAcceptablePassword(newPassword)) {
            throw new BadRequestException(PASSWORD_RULE);
        }

        String tokenHash = hashToken(request.getToken().trim());
        Timestamp now = new Timestamp(System.currentTimeMillis());

        PasswordResetToken tokenEntity = passwordResetTokenRepository.findWithUserByTokenHash(tokenHash)
                .orElseThrow(() -> new BadRequestException(RESET_LINK_REJECTED));

        if (tokenEntity.getUsedAt() != null
                || tokenEntity.getExpiresAt() == null
                || !tokenEntity.getExpiresAt().after(now)
                || tokenEntity.getUser() == null
                || !tokenEntity.getUser().isEnabled()) {
            throw new BadRequestException(RESET_LINK_REJECTED);
        }

        int userId = tokenEntity.getUser().getId();

        // Atomic single-use check & consumption inside the transaction.
        int consumed = passwordResetTokenRepository.consumeIfValid(tokenHash, now);
        if (consumed != 1) {
            throw new BadRequestException(RESET_LINK_REJECTED);
        }

        User user = repository.findById(userId)
                .filter(User::isEnabled)
                .orElseThrow(() -> new BadRequestException(RESET_LINK_REJECTED));

        user.setPassword(passwordEncoder.encode(newPassword));
        user.setOtpforgotpassword(null);
        user.setOtpForgotPasswordExpiresAt(null);
        user.setOtpForgotPasswordAttempts(0);
        repository.save(user);

        passwordResetTokenRepository.deleteUnusedByUserId(userId);
        revokeAllUserTokens(user);
        forgetTrustedDevices(user);

        log.info("Password reset completed via single-use link for account {}", userId);
        return BasicResponse.builder()
                .message("Your password has been reset. Sign in with your new password.")
                .status(0)
                .build();
    }

    public BasicResponse recoverPasswordWeb(String identifier, String otp,
                                            String newPassword,
                                            String confirmPassword) {
        throw new BadRequestException(
                "Password recovery now uses a single-use reset link sent to your email. Please request a new reset link.");
    }

    String generatePasswordResetToken() {
        byte[] raw = new byte[32];
        OTP_RANDOM.nextBytes(raw);
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    String buildPasswordResetLink(String rawToken) {
        String base = (frontendUrl == null || frontendUrl.isBlank())
                ? "http://localhost:3000"
                : frontendUrl.trim().replaceAll("/+$", "");
        String encodedToken = java.net.URLEncoder.encode(rawToken, java.nio.charset.StandardCharsets.UTF_8);
        return base + "/reset-password?token=" + encodedToken;
    }

    int effectivePasswordResetExpirationMinutes() {
        return passwordResetExpirationMinutes > 0 ? passwordResetExpirationMinutes : 15;
    }

    /** Resolves an account by email (primary) or Kenyan phone fallback for password recovery. */
    private User resolveUserForPasswordReset(String rawIdentifier) {
        String trimmed = rawIdentifier.trim();
        if (trimmed.contains("@")) {
            return repository.findByEmail(trimmed.toLowerCase(Locale.ROOT)).orElse(null);
        }
        try {
            return repository.findByPhone(normalizeKenyanPhone(trimmed));
        } catch (BadRequestException invalidPhone) {
            return null;
        }
    }
    /** Drops every trusted device on an account, so each one is challenged again. */
    private void forgetTrustedDevices(User user) {
        try {
            trustedDeviceRepository.deleteAllByUserfk(user.getId());
            log.info("Trusted devices cleared for account {} after a password reset", user.getId());
        } catch (Exception exception) {
            // Never let this stop a recovery -- the password is already changed.
            log.error("Could not clear trusted devices for account {}", user.getId(), exception);
        }
    }

    private String normalizeKenyanPhone(String phone) {
        if (phone == null) throw new BadRequestException("A phone number is required");
        String digits = phone.replaceAll("[^0-9]", "");
        if (digits.matches("0[17]\\d{8}")) return "254" + digits.substring(1);
        if (digits.matches("[17]\\d{8}")) return "254" + digits;
        if (digits.matches("254[17]\\d{8}")) return digits;
        throw new BadRequestException("Enter a valid Kenyan mobile number");
    }
}
