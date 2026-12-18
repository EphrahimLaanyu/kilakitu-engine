package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.RegisterRequest;
import com.nawiri.rentpesa.engine.dto.UpdateProfileRequest;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.exception.EntityExistsException;
import com.nawiri.rentpesa.engine.repository.TokenRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.service.UserService;
import com.nawiri.rentpesa.engine.utils.Common;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

@Service
@RequiredArgsConstructor
@Slf4j
public class UserServiceImpl implements UserService {
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenRepository tokenRepository;
    @Override
    public User create(RegisterRequest request) {
        String firstname = request.getFirstname() == null ? "" : request.getFirstname().trim();
        String lastname = request.getLastname() == null ? "" : request.getLastname().trim();
        String name = (firstname + " " + lastname).trim();
        String email = request.getEmail() == null ? "" : request.getEmail().trim().toLowerCase();
        String phone = normalizeKenyanPhone(request.getPhone());
        Role role = request.getRole();
        if (firstname.length() < 2 || lastname.length() < 2 || !email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            throw new BadRequestException("Enter a valid first name, last name and email address");
        }
        if (role != Role.ADMIN && role != Role.MANAGER) {
            throw new BadRequestException("Select a valid staff role");
        }
        Optional<User> user = userRepository.findByEmail(email);
        if (user.isPresent()) throw new EntityExistsException("The email already exists");

        User user2 = userRepository.findByPhone(phone);
        if (user2 != null) throw new EntityExistsException("The phone already exists");
        String temporaryPassword = Common.randomAlphaNumeric(10);
        var u = User.builder()
                .name(name)
                .firstname(firstname)
                .lastname(lastname)
                .email(email)
                .phone(phone)
                .password(passwordEncoder.encode(temporaryPassword))
                .role(role)
                .roles(role.name())
                .otp(Common.randomAlphabetic(5))
                .lipamdogomdogo(0)
                .paybillref("nil")
                .status(1)
                .datecreated(new Timestamp(System.currentTimeMillis()))
                .build();
        User saved = userRepository.save(u);
        // Only once the account exists: an email with a password for an
        // account that failed to save helped nobody.
        // This used to be Executors.newSingleThreadExecutor(), created fresh on
        // every staff account and never shut down, so each call leaked a
        // non-daemon thread that outlived the request. runAsync uses the shared
        // pool, which is bounded and reused.
        CompletableFuture.runAsync(() -> Common.sendEmail("Your KilaKitu staff account",
                "Your temporary password is " + temporaryPassword + ". Change it after signing in.", email))
                .exceptionally(failure -> {
                    // A staff account that saved must not look like a failure
                    // because the password email did not send. Say so loudly
                    // instead; the password can be reset.
                    log.error("Staff account {} was created but its password email failed", email, failure);
                    return null;
                });
        return saved;
    }

    @Override
    public List<User> findAll() {
        return userRepository.findAll();
    }

    @Override
    public List<User> findAllUsers() {
        // Managers are staff too; listing only ADMIN hid them from the admin app.
        List<User> staff = new java.util.ArrayList<>(userRepository.findAllByRolesAndStatus("ADMIN", 1));
        staff.addAll(userRepository.findAllByRolesAndStatus("MANAGER", 1));
        return staff;
    }

    @Override
    public List<User> findAllCustomers() {
        // Every customer, not only the verified ones. This used to filter on
        // status = 1, which hid everybody who signed up and never got their
        // code through - on the live shop that was 85 people out of 112, and
        // they are exactly the ones worth chasing. The screen shows the
        // verification state per row and can filter on it.
        return userRepository.findAllByRoles("USER");
    }

    @Override
    public User edit(int id, String firstname, String lastname, String email, String phone) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("The user does not exist"));
        String cleanFirstname = firstname == null ? "" : firstname.trim();
        String cleanLastname = lastname == null ? "" : lastname.trim();
        String cleanName = (cleanFirstname + " " + cleanLastname).trim();
        String cleanEmail = email == null ? "" : email.trim().toLowerCase();
        String cleanPhone = normalizeKenyanPhone(phone);
        if (cleanFirstname.length() < 2 || cleanLastname.length() < 2 || !cleanEmail.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            throw new BadRequestException("Enter a valid first name, last name and email address");
        }
        // Sign-in and password reset look accounts up by email and phone. A
        // second account with the same one made those lookups fail for both,
        // and let an edit quietly take over someone else's reset codes.
        userRepository.findByEmail(cleanEmail).filter(other -> other.getId() != id).ifPresent(other -> {
            throw new EntityExistsException("Another account already uses that email");
        });
        User samePhone = userRepository.findByPhone(cleanPhone);
        if (samePhone != null && samePhone.getId() != id) {
            throw new EntityExistsException("Another account already uses that phone number");
        }
        user.setName(cleanName);
        user.setFirstname(cleanFirstname);
        user.setLastname(cleanLastname);
        user.setEmail(cleanEmail);
        if (!cleanPhone.equals(user.getPhone())) {
            user.setPhone(cleanPhone);
            user.setPhoneVerified(false);
        }
        return userRepository.save(user);
    }

    @Override
    public User getProfile(int userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new EntityNotFoundException("The user does not exist"));
    }

    @Override
    @Transactional
    public User updateProfile(int userId, UpdateProfileRequest request) {
        if (request == null) {
            throw new BadRequestException("Provide profile details to update");
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new EntityNotFoundException("The user does not exist"));

        boolean changed = false;

        // Support either separate firstname/lastname or a combined name string.
        String reqFirst = request.getFirstname();
        String reqLast = request.getLastname();
        String reqName = request.getName();

        if (reqFirst == null && reqLast == null && reqName != null && !reqName.isBlank()) {
            String trimmedName = reqName.trim();
            int spaceIdx = trimmedName.indexOf(' ');
            if (spaceIdx > 0) {
                reqFirst = trimmedName.substring(0, spaceIdx).trim();
                reqLast = trimmedName.substring(spaceIdx + 1).trim();
            } else {
                reqFirst = trimmedName;
            }
        }

        if (reqFirst != null) {
            String cleanFirst = reqFirst.trim();
            if (cleanFirst.length() < 2) {
                throw new BadRequestException("First name must be at least 2 characters");
            }
            if (cleanFirst.length() > 100) {
                throw new BadRequestException("First name must be 100 characters or fewer");
            }
            user.setFirstname(cleanFirst);
            changed = true;
        }

        if (reqLast != null) {
            String cleanLast = reqLast.trim();
            if (!cleanLast.isEmpty() && cleanLast.length() < 2) {
                throw new BadRequestException("Last name must be at least 2 characters");
            }
            if (cleanLast.length() > 100) {
                throw new BadRequestException("Last name must be 100 characters or fewer");
            }
            user.setLastname(cleanLast.isEmpty() ? null : cleanLast);
            changed = true;
        }

        if (reqFirst != null || reqLast != null) {
            String first = user.getFirstname() == null ? "" : user.getFirstname().trim();
            String last = user.getLastname() == null ? "" : user.getLastname().trim();
            String combined = (first + " " + last).trim();
            if (!combined.isEmpty()) {
                user.setName(combined);
            }
        }

        if (request.getPhone() != null) {
            String rawPhone = request.getPhone().trim();
            if (!rawPhone.isEmpty()) {
                String cleanPhone = normalizeKenyanPhone(rawPhone);
                User samePhone = userRepository.findByPhone(cleanPhone);
                if (samePhone != null && samePhone.getId() != user.getId()) {
                    throw new EntityExistsException("Another account already uses that phone number");
                }
                if (!cleanPhone.equals(user.getPhone())) {
                    user.setPhone(cleanPhone);
                    // Manual entry without SMS OTP verification always defaults to false.
                    user.setPhoneVerified(false);
                    changed = true;
                }
            }
        }

        if (request.getDefaultDeliveryAddress() != null) {
            String cleanAddress = request.getDefaultDeliveryAddress().trim();
            if (cleanAddress.length() > 255) {
                throw new BadRequestException("Delivery address must be 255 characters or fewer");
            }
            user.setDefaultDeliveryAddress(cleanAddress.isEmpty() ? null : cleanAddress);
            changed = true;
        }

        if (!changed) {
            return user;
        }

        try {
            User saved = userRepository.save(user);
            log.info("Updated profile for account {}", saved.getId());
            return saved;
        } catch (DataIntegrityViolationException duplicate) {
            throw new EntityExistsException("Another account already uses that phone number");
        }
    }

    @Override
    @Transactional
    public User delete(int id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("The user does not exist"));
        user.setStatus(-1);
        user.setOtp(null);
        user.setOtpExpiresAt(null);
        user.setOtpAttempts(0);
        User saved = userRepository.save(user);
        // A removed account must stop working now, not when its token expires.
        tokenRepository.lockAllUserRefreshTokens(user.getId());
        tokenRepository.revokeAllByUserId(user.getId());
        return saved;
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
