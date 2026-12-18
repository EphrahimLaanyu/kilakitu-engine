package com.nawiri.rentpesa.engine.serviceimpl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nawiri.rentpesa.engine.dto.AuthenticationResponse;
import com.nawiri.rentpesa.engine.dto.BasicResponse;
import com.nawiri.rentpesa.engine.dto.ChangePasswordRequest;
import com.nawiri.rentpesa.engine.dto.GoogleAuthRequest;
import com.nawiri.rentpesa.engine.dto.ResetPasswordRequest;
import com.nawiri.rentpesa.engine.dto.ResetTokenValidationResponse;
import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.entity.PasswordResetToken;
import com.nawiri.rentpesa.engine.entity.Token;
import com.nawiri.rentpesa.engine.entity.TokenType;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.exception.EmailNotVerifiedException;
import com.nawiri.rentpesa.engine.repository.PasswordResetTokenRepository;
import com.nawiri.rentpesa.engine.repository.TokenRepository;
import com.nawiri.rentpesa.engine.repository.TrustedDeviceRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.security.AttemptLimiter;
import com.nawiri.rentpesa.engine.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestTemplate;

import java.lang.reflect.Proxy;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class PasswordResetFlowTest {

    private PasswordEncoder passwordEncoder;
    private JwtService jwtService;
    private Map<Integer, User> usersById;
    private List<PasswordResetToken> resetTokens;
    private List<Token> userTokens;
    private List<String> sentResetLinks;
    private AtomicInteger lockUserRefreshCalls;
    private GoogleTokenVerifier.GoogleUserInfo nextGoogleUser;
    private AuthenticationService authService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        jwtService = new JwtService();
        String key = Base64.getEncoder().encodeToString(
                "test-only-signing-key-wide-enough-for-hmac-sha256".getBytes(StandardCharsets.UTF_8));
        ReflectionTestUtils.setField(jwtService, "secretKey", key);
        ReflectionTestUtils.setField(jwtService, "jwtExpiration", 60_000L);
        ReflectionTestUtils.setField(jwtService, "refreshExpiration", 120_000L);

        usersById = new ConcurrentHashMap<>();
        resetTokens = new ArrayList<>();
        userTokens = new ArrayList<>();
        sentResetLinks = new ArrayList<>();
        lockUserRefreshCalls = new AtomicInteger(0);
        AtomicLong tokenIdSeq = new AtomicLong(1);
        AtomicInteger tblTokenIdSeq = new AtomicInteger(100);

        UserRepository userRepo = proxy(UserRepository.class, (method, args) -> {
            switch (method) {
                case "findByEmail": {
                    String email = (String) args[0];
                    return usersById.values().stream()
                            .filter(u -> email != null && email.equalsIgnoreCase(u.getEmail()))
                            .findFirst();
                }
                case "findById": {
                    Integer id = (Integer) args[0];
                    return Optional.ofNullable(usersById.get(id));
                }
                case "save": {
                    User u = (User) args[0];
                    usersById.put(u.getId(), u);
                    return u;
                }
                default:
                    throw new UnsupportedOperationException("Unexpected UserRepository method: " + method);
            }
        });

        PasswordResetTokenRepository resetRepo = proxy(PasswordResetTokenRepository.class, (method, args) -> {
            switch (method) {
                case "save": {
                    PasswordResetToken t = (PasswordResetToken) args[0];
                    if (t.getId() == null) {
                        t.setId(tokenIdSeq.getAndIncrement());
                    }
                    resetTokens.add(t);
                    return t;
                }
                case "deleteUnusedByUserId": {
                    Integer userId = (Integer) args[0];
                    int before = resetTokens.size();
                    resetTokens.removeIf(t -> t.getUser().getId() == userId && t.getUsedAt() == null);
                    return before - resetTokens.size();
                }
                case "findWithUserByTokenHash": {
                    String hash = (String) args[0];
                    return resetTokens.stream()
                            .filter(t -> hash.equals(t.getTokenHash()))
                            .findFirst();
                }
                case "consumeIfValid": {
                    String hash = (String) args[0];
                    Timestamp now = (Timestamp) args[1];
                    for (PasswordResetToken t : resetTokens) {
                        if (hash.equals(t.getTokenHash())
                                && t.getUsedAt() == null
                                && t.getExpiresAt() != null
                                && t.getExpiresAt().after(now)) {
                            t.setUsedAt(now);
                            return 1;
                        }
                    }
                    return 0;
                }
                default:
                    throw new UnsupportedOperationException("Unexpected PasswordResetTokenRepository method: " + method);
            }
        });

        TokenRepository tokenRepo = proxy(TokenRepository.class, (method, args) -> {
            switch (method) {
                case "lockAllUserRefreshTokens": {
                    lockUserRefreshCalls.incrementAndGet();
                    Integer userId = (Integer) args[0];
                    return userTokens.stream()
                            .filter(t -> t.getUser() != null && t.getUser().getId() == userId && t.getTokentype() == TokenType.REFRESH)
                            .map(Token::getId)
                            .toList();
                }
                case "revokeAllByUserId": {
                    Integer userId = (Integer) args[0];
                    int count = 0;
                    for (Token t : userTokens) {
                        if (t.getUser() != null && t.getUser().getId() == userId && (!t.isExpired() || !t.isRevoked())) {
                            t.setExpired(true);
                            t.setRevoked(true);
                            count++;
                        }
                    }
                    return count;
                }
                case "findByToken": {
                    String raw = (String) args[0];
                    return userTokens.stream()
                            .filter(t -> raw != null && raw.equals(t.getToken()))
                            .findFirst();
                }
                case "findLiveSessionIdsNewestFirst": {
                    return List.of();
                }
                case "saveAll": {
                    @SuppressWarnings("unchecked")
                    Iterable<Token> items = (Iterable<Token>) args[0];
                    List<Token> saved = new ArrayList<>();
                    for (Token t : items) {
                        if (t.getId() == null || t.getId() == 0) {
                            t.setId(tblTokenIdSeq.getAndIncrement());
                        }
                        userTokens.add(t);
                        saved.add(t);
                    }
                    return saved;
                }
                default:
                    throw new UnsupportedOperationException("Unexpected TokenRepository method: " + method);
            }
        });

        TrustedDeviceRepository trustedDeviceRepo = proxy(TrustedDeviceRepository.class, (method, args) -> {
            if ("deleteAllByUserfk".equals(method)) {
                return null;
            }
            throw new UnsupportedOperationException("Unexpected TrustedDeviceRepository method: " + method);
        });

        ResendEmailService fakeResend = new ResendEmailService(new RestTemplate(), new ObjectMapper()) {
            @Override
            public void sendPasswordResetLink(String toEmail, String firstName, String resetLink, int expirationMinutes) {
                sentResetLinks.add(resetLink);
            }
        };

        GoogleTokenVerifier fakeGoogleVerifier = new GoogleTokenVerifier(
                new RestTemplate(), new ObjectMapper(), "test-client", "https://oauth2.googleapis.com/tokeninfo") {
            @Override
            public GoogleUserInfo verify(String idToken) {
                return nextGoogleUser;
            }
        };

        AttemptLimiter limiter = new AttemptLimiter(null);
        ReflectionTestUtils.setField(limiter, "enabled", false);

        TransactionTemplate immediateTx = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) throws TransactionException {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };

        authService = new AuthenticationService(
                userRepo,
                tokenRepo,
                passwordEncoder,
                jwtService,
                null,
                null,
                fakeResend,
                fakeGoogleVerifier,
                null,
                limiter,
                trustedDeviceRepo,
                resetRepo,
                immediateTx
        );
        ReflectionTestUtils.setField(authService, "frontendUrl", "http://localhost:3000/");
        ReflectionTestUtils.setField(authService, "passwordResetExpirationMinutes", 15);
    }

    @Test
    void forgotPasswordReturnsGenericMessageWithoutLeakingMissingOrDisabledAccounts() {
        User disabled = User.builder()
                .id(2)
                .email("disabled@example.com")
                .firstname("Disabled")
                .password(passwordEncoder.encode("OldPass123"))
                .role(Role.USER)
                .status(-1)
                .build();
        usersById.put(disabled.getId(), disabled);

        BasicResponse missingResp = authService.forgotPassword("nobody@example.com");
        BasicResponse disabledResp = authService.forgotPassword("disabled@example.com");

        assertEquals(0, missingResp.getStatus());
        assertEquals(missingResp.getMessage(), disabledResp.getMessage());
        assertTrue(sentResetLinks.isEmpty());
        assertTrue(resetTokens.isEmpty());
    }

    @Test
    void resetLinkIsHashedSingleUseInvalidatesPriorLinksAndRevokesSessions() throws Exception {
        User user = User.builder()
                .id(1)
                .email("shopper@example.com")
                .firstname("Jane")
                .password(passwordEncoder.encode("OldPass123"))
                .role(Role.USER)
                .status(1)
                .build();
        usersById.put(user.getId(), user);

        String rawAccess = jwtService.generateToken(user);
        String rawRefresh = jwtService.generateRefreshToken(user);
        Token access = Token.builder().id(10).user(user).token(rawAccess).tokentype(TokenType.BEARER).sessionid("s1").expired(false).revoked(false).build();
        Token refresh = Token.builder().id(11).user(user).token(rawRefresh).tokentype(TokenType.REFRESH).sessionid("s1").expired(false).revoked(false).build();
        userTokens.add(access);
        userTokens.add(refresh);

        // Request 1
        authService.forgotPassword("  SHOPPER@Example.com ");
        assertEquals(1, sentResetLinks.size());
        String firstLink = sentResetLinks.get(0);
        assertTrue(firstLink.startsWith("http://localhost:3000/reset-password?token="));
        String firstToken = extractToken(firstLink);
        assertTrue(firstToken.length() >= 43);

        // Raw token must never be stored in DB
        assertEquals(1, resetTokens.size());
        assertNotEquals(firstToken, resetTokens.get(0).getTokenHash());
        assertEquals(64, resetTokens.get(0).getTokenHash().length());

        // Validate does not consume the token
        ResetTokenValidationResponse val1 = authService.validatePasswordResetToken(firstToken);
        assertTrue(val1.isValid());
        assertNull(resetTokens.get(0).getUsedAt());

        // Request 2 invalidates prior unused token
        authService.forgotPassword("shopper@example.com");
        assertEquals(2, sentResetLinks.size());
        String secondToken = extractToken(sentResetLinks.get(1));
        assertNotEquals(firstToken, secondToken);
        assertFalse(authService.validatePasswordResetToken(firstToken).isValid());
        assertTrue(authService.validatePasswordResetToken(secondToken).isValid());

        // Weak or mismatched password rejected without consuming token
        assertThrows(BadRequestException.class, () -> authService.resetPassword(
                ResetPasswordRequest.builder().token(secondToken).newPassword("short1").confirmPassword("short1").build()));
        assertThrows(BadRequestException.class, () -> authService.resetPassword(
                ResetPasswordRequest.builder().token(secondToken).newPassword("NewPass123").confirmPassword("DiffPass123").build()));
        assertTrue(authService.validatePasswordResetToken(secondToken).isValid());

        // Consume second token once
        BasicResponse resetResp = authService.resetPassword(
                ResetPasswordRequest.builder().token(secondToken).newPassword("NewPass123").confirmPassword("NewPass123").build());
        assertEquals(0, resetResp.getStatus());
        assertTrue(passwordEncoder.matches("NewPass123", usersById.get(1).getPassword()));

        // All sessions locked and revoked
        assertEquals(1, lockUserRefreshCalls.get());
        assertTrue(access.isExpired() && access.isRevoked());
        assertTrue(refresh.isExpired() && refresh.isRevoked());

        // Revoked refresh token must now be rejected with 401 + Cache-Control: no-store
        MockHttpServletRequest refreshReq = new MockHttpServletRequest();
        refreshReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + rawRefresh);
        MockHttpServletResponse refreshResp = new MockHttpServletResponse();
        authService.refreshToken(refreshReq, refreshResp);
        assertEquals(401, refreshResp.getStatus());
        assertEquals("no-store", refreshResp.getHeader(HttpHeaders.CACHE_CONTROL));

        // Replaying the same token fails (single-use)
        assertFalse(authService.validatePasswordResetToken(secondToken).isValid());
        assertThrows(BadRequestException.class, () -> authService.resetPassword(
                ResetPasswordRequest.builder().token(secondToken).newPassword("AnotherPass123").confirmPassword("AnotherPass123").build()));
    }

    @Test
    void refreshTokenRejectsExpiredMismatchedAndAccessTokensWith401() throws Exception {
        User alice = User.builder().id(10).email("alice@example.com").password("x").role(Role.USER).status(1).build();
        User bob = User.builder().id(11).email("bob@example.com").password("x").role(Role.USER).status(1).build();
        usersById.put(alice.getId(), alice);
        usersById.put(bob.getId(), bob);

        // 1. Access token presented as refresh token -> 401
        String aliceAccess = jwtService.generateToken(alice);
        MockHttpServletRequest req1 = new MockHttpServletRequest();
        req1.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + aliceAccess);
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        authService.refreshToken(req1, res1);
        assertEquals(401, res1.getStatus());

        // 2. Refresh token stored with expired=true -> 401
        String expiredRefresh = jwtService.generateRefreshToken(alice);
        userTokens.add(Token.builder().id(30).user(alice).token(expiredRefresh).tokentype(TokenType.REFRESH)
                .sessionid("s-exp").expired(true).revoked(false).build());
        MockHttpServletRequest req2 = new MockHttpServletRequest();
        req2.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + expiredRefresh);
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        authService.refreshToken(req2, res2);
        assertEquals(401, res2.getStatus());

        // 3. Refresh token whose DB owner mismatches JWT subject -> 401
        String mismatchedRefresh = jwtService.generateRefreshToken(alice);
        userTokens.add(Token.builder().id(31).user(bob).token(mismatchedRefresh).tokentype(TokenType.REFRESH)
                .sessionid("s-mis").expired(false).revoked(false).build());
        MockHttpServletRequest req3 = new MockHttpServletRequest();
        req3.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + mismatchedRefresh);
        MockHttpServletResponse res3 = new MockHttpServletResponse();
        authService.refreshToken(req3, res3);
        assertEquals(401, res3.getStatus());
    }

    @Test
    void googleSignInLinksActiveAccountSafelyAndRefusesUnverifiedOrSuspendedAccounts() {
        // 1. Active ADMIN account linked cleanly without losing role or existing data
        User activeAdmin = User.builder()
                .id(40)
                .email("owner@kilakitu.co.ke")
                .firstname("Owner")
                .lastname("Admin")
                .name("Owner Admin")
                .phone("254712345678")
                .password(passwordEncoder.encode("AdminPass1"))
                .role(Role.ADMIN)
                .roles("ADMIN")
                .status(1)
                .build();
        usersById.put(activeAdmin.getId(), activeAdmin);

        nextGoogleUser = new GoogleTokenVerifier.GoogleUserInfo(
                "sub-admin", "owner@kilakitu.co.ke", "Owner", "Admin", "Owner Admin");
        AuthenticationResponse linked = authService.authenticateWithGoogle(
                GoogleAuthRequest.builder().idToken("valid-token").build());
        assertNotNull(linked.getAccessToken());
        assertNotNull(linked.getRefreshToken());
        assertEquals(Role.ADMIN, linked.getUser().getRole());
        assertEquals(40, linked.getUser().getId());
        assertEquals("254712345678", linked.getUser().getPhone());

        // 2. Unverified USER registration (pending OTP) -> EmailNotVerifiedException (no silent activation)
        User unverified = User.builder()
                .id(41)
                .email("pending@example.com")
                .firstname("Pending")
                .password(passwordEncoder.encode("UserPass123"))
                .role(Role.USER)
                .roles("USER")
                .otp(passwordEncoder.encode("123456"))
                .otpExpiresAt(new Timestamp(System.currentTimeMillis() + 60_000L))
                .status(-1)
                .build();
        usersById.put(unverified.getId(), unverified);

        nextGoogleUser = new GoogleTokenVerifier.GoogleUserInfo(
                "sub-pending", "pending@example.com", "Pending", "User", "Pending User");
        assertThrows(EmailNotVerifiedException.class, () ->
                authService.authenticateWithGoogle(GoogleAuthRequest.builder().idToken("valid-token").build()));
        assertEquals(-1, usersById.get(41).getStatus());

        // 3. Deleted/suspended ADMIN account (status = -1, no pending OTP) -> AccessDeniedException
        User suspendedAdmin = User.builder()
                .id(42)
                .email("former-admin@kilakitu.co.ke")
                .firstname("Former")
                .password(passwordEncoder.encode("AdminPass1"))
                .role(Role.ADMIN)
                .roles("ADMIN")
                .status(-1)
                .build();
        usersById.put(suspendedAdmin.getId(), suspendedAdmin);

        nextGoogleUser = new GoogleTokenVerifier.GoogleUserInfo(
                "sub-former", "former-admin@kilakitu.co.ke", "Former", "Admin", "Former Admin");
        assertThrows(AccessDeniedException.class, () ->
                authService.authenticateWithGoogle(GoogleAuthRequest.builder().idToken("valid-token").build()));
        assertEquals(-1, usersById.get(42).getStatus());
    }

    @Test
    void changePasswordRejectsReuseRevokesTokensAndDtosExcludeSecretsFromToString() {
        User user = User.builder()
                .id(5)
                .email("admin@example.com")
                .firstname("Admin")
                .password(passwordEncoder.encode("CurrentPass1"))
                .role(Role.ADMIN)
                .status(1)
                .build();
        usersById.put(user.getId(), user);

        Token refresh = Token.builder().id(20).user(user).token("ref").tokentype(TokenType.REFRESH).expired(false).revoked(false).build();
        userTokens.add(refresh);

        BasicResponse reuse = authService.changePassword(user, "CurrentPass1", "CurrentPass1", "CurrentPass1");
        assertEquals(-1, reuse.getStatus());

        BasicResponse ok = authService.changePassword(user, "CurrentPass1", "StrongerPass2", "StrongerPass2");
        assertEquals(0, ok.getStatus());
        assertTrue(passwordEncoder.matches("StrongerPass2", usersById.get(5).getPassword()));
        assertEquals(1, lockUserRefreshCalls.get());
        assertTrue(refresh.isExpired() && refresh.isRevoked());

        ResetPasswordRequest resetDto = ResetPasswordRequest.builder()
                .token("secret-token-xyz")
                .newPassword("SecretPass1")
                .confirmPassword("SecretPass1")
                .build();
        assertFalse(resetDto.toString().contains("secret-token-xyz"));
        assertFalse(resetDto.toString().contains("SecretPass1"));

        ChangePasswordRequest changeDto = ChangePasswordRequest.builder()
                .oldPassword("OldSecret1")
                .newPassword("NewSecret2")
                .confirmPassword("NewSecret2")
                .build();
        assertFalse(changeDto.toString().contains("OldSecret1"));
        assertFalse(changeDto.toString().contains("NewSecret2"));
    }

    private static String extractToken(String link) {
        int idx = link.indexOf("token=");
        assertTrue(idx > 0);
        return URLDecoder.decode(link.substring(idx + 6), StandardCharsets.UTF_8);
    }

    @FunctionalInterface
    private interface MethodHandler {
        Object handle(String methodName, Object[] args);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> iface, MethodHandler handler) {
        return (T) Proxy.newProxyInstance(
                iface.getClassLoader(),
                new Class<?>[]{iface},
                (proxy, method, args) -> {
                    if ("toString".equals(method.getName())) return iface.getSimpleName() + "Proxy";
                    if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                    if ("equals".equals(method.getName())) return proxy == args[0];
                    return handler.handle(method.getName(), args);
                }
        );
    }
}
