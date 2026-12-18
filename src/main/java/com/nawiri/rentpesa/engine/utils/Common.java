package com.nawiri.rentpesa.engine.utils;

import com.nawiri.rentpesa.engine.dto.SmsRequest;
import jakarta.mail.Authenticator;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;

import java.security.SecureRandom;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

public final class Common {
    private static final Logger log = LoggerFactory.getLogger(Common.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHA_NUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final String ALPHABETIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final String NUMERIC = "0123456789";
    /** So "no mail account configured" is reported once, not once per sign-up. */
    private static final AtomicBoolean MAIL_UNCONFIGURED_REPORTED = new AtomicBoolean(false);
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}$",
            Pattern.CASE_INSENSITIVE
    );

    private Common() {
    }

    public static String randomAlphaNumeric(int count) {
        return randomFrom(ALPHA_NUMERIC, count);
    }

    public static String randomAlphabetic(int count) {
        return randomFrom(ALPHABETIC, count);
    }

    /**
     * A numeric one-time code.
     *
     * Digits rather than letters because these are typed on a phone keypad,
     * often from an SMS, sometimes by someone reading them aloud. Letters
     * invited O-versus-0 and I-versus-1 mistakes for no security gain.
     */
    public static String randomNumeric(int count) {
        return randomFrom(NUMERIC, count);
    }

    private static String randomFrom(String alphabet, int count) {
        if (count < 1) {
            return "";
        }

        StringBuilder builder = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            builder.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        }
        return builder.toString();
    }

    public static void sendSms(String message, String mobile) {
        String apiKey = requiredEnvironmentValue("SMS_API_KEY");
        String partnerId = requiredEnvironmentValue("SMS_PARTNER_ID");
        String endpoint = environmentValue(
                "SMS_API_ENDPOINT",
                "https://quicksms.advantasms.com/api/services/sendsms"
        );
        String senderId = environmentValue("SMS_SENDER_ID", "KILAKITU");

        SmsRequest smsRequest = new SmsRequest(apiKey, partnerId, message, senderId, mobile);
        ResponseEntity<String> response = new RestTemplate()
                .postForEntity(endpoint, smsRequest, String.class);

        if (response.getStatusCode().is2xxSuccessful()) {
            log.info("SMS sent successfully to phone ending {}", phoneSuffix(mobile));
        } else {
            log.warn("SMS delivery failed with status {}", response.getStatusCode());
        }
    }

    public static boolean emailVerify(String email) {
        return email != null && EMAIL_PATTERN.matcher(email.trim()).matches();
    }

    public static Double toRad(Double value) {
        return value * Math.PI / 180.0;
    }

    public static long distance(double lat1, double lon1, double lat2, double lon2) {
        final int earthRadiusKm = 6371;
        double latitudeDistance = toRad(lat2 - lat1);
        double longitudeDistance = toRad(lon2 - lon1);
        double haversine = Math.sin(latitudeDistance / 2.0) * Math.sin(latitudeDistance / 2.0)
                + Math.cos(toRad(lat1)) * Math.cos(toRad(lat2))
                * Math.sin(longitudeDistance / 2.0) * Math.sin(longitudeDistance / 2.0);
        double centralAngle = 2.0 * Math.atan2(Math.sqrt(haversine), Math.sqrt(1.0 - haversine));
        return Math.round(earthRadiusKm * centralAngle);
    }

    /**
     * True when this shop has mail credentials. MAIL_* is documented as
     * optional, so a shop running without email is a supported setup, not a
     * fault - and must not be reported as one on every single sign-up.
     */
    public static boolean isMailConfigured() {
        return System.getenv("MAIL_USERNAME") != null && !System.getenv("MAIL_USERNAME").isBlank()
                && System.getenv("MAIL_PASSWORD") != null && !System.getenv("MAIL_PASSWORD").isBlank();
    }

    public static void sendEmail(String subject, String content, String emailAddress) {
        // Mail is optional, so an unconfigured mail account is handled the way
        // SmsServiceImpl handles a missing SMS token: skip, say so in the log,
        // and never fail the thing the customer was actually doing.
        //
        // This used to throw IllegalStateException from requiredEnvironmentValue
        // instead. Every caller runs on CompletableFuture.runAsync, so the
        // throw became a logged stack trace - one per sign-up, per sign-in code
        // and per password reset on a shop with no mail account. Thousands of
        // stack traces reporting a supported configuration, which is exactly
        // the noise that hides a real error when one arrives.
        if (!isMailConfigured()) {
            if (MAIL_UNCONFIGURED_REPORTED.compareAndSet(false, true)) {
                log.warn("MAIL_USERNAME/MAIL_PASSWORD are not set, so no email will be sent. "
                        + "This is logged once. SMS is unaffected.");
            }
            return;
        }

        String username = System.getenv("MAIL_USERNAME");
        String password = System.getenv("MAIL_PASSWORD");
        String host = environmentValue("MAIL_HOST", "mail.kilakitu.co.ke");
        String port = environmentValue("MAIL_PORT", "465");

        Properties properties = new Properties();
        properties.put("mail.smtp.host", host);
        properties.put("mail.smtp.port", port);
        properties.put("mail.smtp.ssl.enable", "true");
        properties.put("mail.smtp.auth", "true");
        // Without these three, JavaMail waits forever. Every caller of this
        // method runs it on CompletableFuture.runAsync, which uses the shared
        // ForkJoin pool - so one unreachable mail server does not just lose an
        // email, it permanently consumes a pool thread. Enough of those and
        // every runAsync in the engine stops silently: order confirmation SMS,
        // the OVERSOLD staff alert, review requests. No exception, no log line.
        properties.put("mail.smtp.connectiontimeout", environmentValue("MAIL_CONNECT_TIMEOUT_MS", "5000"));
        properties.put("mail.smtp.timeout", environmentValue("MAIL_READ_TIMEOUT_MS", "10000"));
        properties.put("mail.smtp.writetimeout", environmentValue("MAIL_WRITE_TIMEOUT_MS", "10000"));

        Session session = Session.getInstance(properties, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(username, password);
            }
        });

        try {
            MimeMessage message = new MimeMessage(session);
            message.setFrom(new InternetAddress(username));
            message.addRecipient(Message.RecipientType.TO, new InternetAddress(emailAddress));
            message.setSubject(subject);
            message.setText(content);
            Transport.send(message);
        } catch (MessagingException exception) {
            throw new IllegalStateException("Email could not be sent", exception);
        }
    }

    private static String requiredEnvironmentValue(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is not configured");
        }
        return value;
    }

    private static String environmentValue(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String phoneSuffix(String phone) {
        if (phone == null || phone.length() <= 4) {
            return "****";
        }
        return phone.substring(phone.length() - 4);
    }
}
