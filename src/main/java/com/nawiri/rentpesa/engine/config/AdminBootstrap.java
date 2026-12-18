package com.nawiri.rentpesa.engine.config;

import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.utils.Common;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.util.List;

/**
 * Creates the first administrator on a brand-new database.
 *
 * Registration always creates a USER, and the only way to create staff is an
 * endpoint that itself requires staff. On an empty database that means nobody
 * can ever reach the admin app. This closes that gap, and nothing more:
 *
 *  - it acts only when the shop has no ADMIN or MANAGER at all;
 *  - it never promotes an account that already exists on that email or phone;
 *  - it refuses a password shorter than 12 characters;
 *  - it never writes the password to the log.
 *
 * Set BOOTSTRAP_ADMIN_EMAIL, BOOTSTRAP_ADMIN_PHONE and BOOTSTRAP_ADMIN_PASSWORD
 * for the first boot, sign in, then remove the password from the environment.
 *
 * Two engines starting together against one empty database would both count
 * zero staff, so the check-then-create runs under a Postgres advisory lock.
 * Any failure is logged rather than thrown: an ApplicationRunner that throws
 * stops the whole application, and a shop that will not start is worse than a
 * missing admin.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AdminBootstrap implements ApplicationRunner {

    /** Arbitrary but fixed: identifies this job's advisory lock. */
    private static final long LOCK_KEY = 0x4B4C4B01L;
    private static final int MIN_PASSWORD_LENGTH = 12;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    @Value("${app.bootstrap-admin.email:}")
    private String email;

    @Value("${app.bootstrap-admin.phone:}")
    private String phone;

    @Value("${app.bootstrap-admin.password:}")
    private String password;

    @Value("${app.bootstrap-admin.name:KilaKitu Admin}")
    private String name;

    @Override
    public void run(ApplicationArguments args) {
        try {
            transactionTemplate.executeWithoutResult(status -> {
                // Wrapped so the query returns an int rather than Postgres "void".
                jdbcTemplate.queryForObject("SELECT 1 FROM (SELECT pg_advisory_xact_lock(?)) AS l", Integer.class, LOCK_KEY);
                bootstrap();
            });
        } catch (RuntimeException e) {
            log.error("First-admin bootstrap failed; the engine will keep running. Cause: {}", e.getMessage());
        }
    }

    private void bootstrap() {
        long staff = userRepository.countByRoleIn(List.of(Role.ADMIN, Role.MANAGER));
        if (staff > 0) {
            if (!isBlank(password)) {
                log.warn("BOOTSTRAP_ADMIN_PASSWORD is still set but staff already exist. Remove it from the environment.");
            }
            return;
        }

        if (isBlank(email) || isBlank(phone) || isBlank(password)) {
            log.warn("*** This shop has NO admin or manager account, so nobody can sign in to the admin app. "
                    + "Set BOOTSTRAP_ADMIN_EMAIL, BOOTSTRAP_ADMIN_PHONE and BOOTSTRAP_ADMIN_PASSWORD and restart. ***");
            return;
        }

        if (password.length() < MIN_PASSWORD_LENGTH) {
            log.error("BOOTSTRAP_ADMIN_PASSWORD is shorter than {} characters. No admin was created.", MIN_PASSWORD_LENGTH);
            return;
        }

        String normalisedEmail = email.trim().toLowerCase();
        if (!normalisedEmail.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            log.error("BOOTSTRAP_ADMIN_EMAIL is not a valid email address. No admin was created.");
            return;
        }

        String normalisedPhone = normaliseKenyanPhone(phone);
        if (normalisedPhone == null) {
            log.error("BOOTSTRAP_ADMIN_PHONE is not a valid Kenyan mobile number. No admin was created.");
            return;
        }

        if (userRepository.findByEmail(normalisedEmail).isPresent()
                || userRepository.findByPhone(normalisedPhone) != null) {
            log.error("An account already exists on the bootstrap email or phone. It will not be promoted "
                    + "automatically; choose a different email and phone. No admin was created.");
            return;
        }

        Timestamp now = new Timestamp(System.currentTimeMillis());
        User admin = User.builder()
                .name(isBlank(name) ? "KilaKitu Admin" : name.trim())
                .email(normalisedEmail)
                .phone(normalisedPhone)
                .password(passwordEncoder.encode(password))
                .role(Role.ADMIN)
                .roles(Role.ADMIN.name())
                .paybillref(Common.randomAlphabetic(5))
                .otpAttempts(0)
                .status(1)
                .datecreated(now)
                .build();
        userRepository.save(admin);
        log.info("Created the first admin account for {}. Remove BOOTSTRAP_ADMIN_PASSWORD from the environment now.",
                normalisedEmail);
    }

    /** Same rules as registration, so the admin can sign in with the number they typed. */
    static String normaliseKenyanPhone(String raw) {
        if (raw == null) return null;
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.matches("0[17]\\d{8}")) return "254" + digits.substring(1);
        if (digits.matches("[17]\\d{8}")) return "254" + digits;
        if (digits.matches("254[17]\\d{8}")) return digits;
        return null;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
