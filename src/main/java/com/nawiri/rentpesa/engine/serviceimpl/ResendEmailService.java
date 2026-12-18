package com.nawiri.rentpesa.engine.serviceimpl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sends transactional authentication emails through Resend (POST https://api.resend.com/emails).
 *
 * Fails loudly when RESEND_API_KEY / RESEND_FROM_EMAIL are missing or when Resend rejects
 * the request, so auth endpoints never report fake success for undelivered OTP emails.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ResendEmailService {

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    @Value("${resend.api-key:}")
    private String apiKey;

    @Value("${resend.from-email:}")
    private String fromEmail;

    @Value("${resend.api-url:https://api.resend.com/emails}")
    private String apiUrl;

    /**
     * Optional local/sandbox-only recipient override (e.g. your Resend account email while using
     * onboarding@resend.dev before verifying a custom domain). Forced blank under 'prod' profile.
     */
    @Value("${resend.test-to-override:}")
    private String testToOverride;

    public void sendVerificationOtp(String toEmail, String firstName, String otp) {
        String greeting = (firstName == null || firstName.isBlank()) ? "Hi there" : "Hi " + escapeHtml(firstName.trim());
        String subject = "Verify your KilaKitu email address";
        String text = greeting + ",\n\n"
                + "Your KilaKitu email verification code is: " + otp + "\n\n"
                + "This code expires in 10 minutes. If you did not create a KilaKitu account, you can ignore this email.\n";
        String html = "<div style=\"font-family:Arial,sans-serif;max-width:480px;margin:0 auto;padding:24px;color:#111827;\">"
                + "<h2 style=\"margin:0 0 12px;\">Verify your email</h2>"
                + "<p style=\"margin:0 0 16px;\">" + greeting + ", enter the 6-digit code below to activate your KilaKitu account:</p>"
                + "<div style=\"font-size:32px;font-weight:700;letter-spacing:6px;padding:16px;background:#f3f4f6;border-radius:8px;text-align:center;margin:0 0 16px;\">"
                + escapeHtml(otp)
                + "</div>"
                + "<p style=\"margin:0;font-size:13px;color:#6b7280;\">This code expires in 10 minutes. Never share it with anyone.</p>"
                + "</div>";
        sendEmail(toEmail, subject, html, text);
    }

    public void sendPasswordResetLink(String toEmail, String firstName, String resetLink, int expirationMinutes) {
        String greeting = (firstName == null || firstName.isBlank()) ? "Hi there" : "Hi " + escapeHtml(firstName.trim());
        String plainGreeting = (firstName == null || firstName.isBlank()) ? "Hi there" : "Hi " + firstName.trim();
        String expiryText = expirationMinutes + (expirationMinutes == 1 ? " minute" : " minutes");
        String subject = "Reset your KilaKitu password";
        String text = plainGreeting + ",\n\n"
                + "We received a request to reset your KilaKitu password.\n\n"
                + "Use this single-use link to choose a new password:\n"
                + resetLink + "\n\n"
                + "This link expires in " + expiryText + " and can only be used once.\n"
                + "If you did not request a password reset, you can safely ignore this email.\n";
        String safeLink = escapeHtml(resetLink);
        String html = "<div style=\"font-family:Arial,sans-serif;max-width:520px;margin:0 auto;padding:24px;color:#111827;\">"
                + "<h2 style=\"margin:0 0 12px;\">Reset your password</h2>"
                + "<p style=\"margin:0 0 16px;\">" + greeting + ", click the button below to choose a new password for your KilaKitu account:</p>"
                + "<div style=\"text-align:center;margin:24px 0;\">"
                + "<a href=\"" + safeLink + "\" style=\"display:inline-block;padding:12px 24px;background:#111827;color:#ffffff;text-decoration:none;border-radius:6px;font-weight:600;\">Reset Password</a>"
                + "</div>"
                + "<p style=\"margin:0 0 12px;font-size:13px;color:#374151;\">Or copy and paste this link into your browser:</p>"
                + "<p style=\"margin:0 0 16px;font-size:12px;word-break:break-all;color:#2563eb;\"><a href=\"" + safeLink + "\" style=\"color:#2563eb;\">" + safeLink + "</a></p>"
                + "<p style=\"margin:0;font-size:13px;color:#6b7280;\">This single-use link expires in " + escapeHtml(expiryText)
                + ". If you did not request a password reset, you can ignore this email.</p>"
                + "</div>";
        sendEmail(toEmail, subject, html, text);
    }

    public void sendPasswordResetOtp(String toEmail, String firstName, String otp) {
        String greeting = (firstName == null || firstName.isBlank()) ? "Hi there" : "Hi " + escapeHtml(firstName.trim());
        String subject = "Your KilaKitu password reset code";
        String text = greeting + ",\n\n"
                + "Your KilaKitu password reset code is: " + otp + "\n\n"
                + "This code expires in 10 minutes. If you did not request a password reset, you can ignore this email.\n";
        String html = "<div style=\"font-family:Arial,sans-serif;max-width:480px;margin:0 auto;padding:24px;color:#111827;\">"
                + "<h2 style=\"margin:0 0 12px;\">Reset your password</h2>"
                + "<p style=\"margin:0 0 16px;\">" + greeting + ", use the 6-digit code below to reset your KilaKitu password:</p>"
                + "<div style=\"font-size:32px;font-weight:700;letter-spacing:6px;padding:16px;background:#f3f4f6;border-radius:8px;text-align:center;margin:0 0 16px;\">"
                + escapeHtml(otp)
                + "</div>"
                + "<p style=\"margin:0;font-size:13px;color:#6b7280;\">This code expires in 10 minutes. If you did not request this, ignore this email.</p>"
                + "</div>";
        sendEmail(toEmail, subject, html, text);
    }

    public void sendEmail(String toEmail, String subject, String html, String text) {
        if (apiKey == null || apiKey.isBlank()) {
            log.error("Resend email delivery failed: RESEND_API_KEY is not configured");
            throw new BadRequestException("Email verification service is not configured. Set RESEND_API_KEY.");
        }
        if (fromEmail == null || fromEmail.isBlank()) {
            log.error("Resend email delivery failed: RESEND_FROM_EMAIL is not configured");
            throw new BadRequestException("Email verification sender is not configured. Set RESEND_FROM_EMAIL.");
        }
        if (toEmail == null || !toEmail.contains("@")) {
            throw new BadRequestException("A valid recipient email address is required");
        }

        String recipient = toEmail.trim();
        String deliveryTarget = recipient;
        String effectiveSubject = subject;
        if (testToOverride != null && !testToOverride.isBlank() && testToOverride.contains("@")) {
            deliveryTarget = testToOverride.trim();
            effectiveSubject = "[TEST for " + recipient + "] " + subject;
            log.warn("RESEND_TEST_TO_OVERRIDE active: redirecting email for '{}' to '{}'", recipient, deliveryTarget);
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        headers.setBearerAuth(apiKey.trim());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("from", fromEmail.trim());
        payload.put("to", List.of(deliveryTarget));
        payload.put("subject", effectiveSubject);
        payload.put("html", html);
        payload.put("text", text);

        String endpoint = (apiUrl == null || apiUrl.isBlank()) ? "https://api.resend.com/emails" : apiUrl.trim();

        try {
            ResponseEntity<String> response = restTemplate.exchange(
                    endpoint,
                    HttpMethod.POST,
                    new HttpEntity<>(payload, headers),
                    String.class
            );
            if (!response.getStatusCode().is2xxSuccessful()) {
                log.error("Resend rejected email '{}' (from='{}', to='{}', HTTP {}): {}",
                        effectiveSubject, fromEmail.trim(), deliveryTarget, response.getStatusCode(), response.getBody());
                throw new BadRequestException("We could not send the verification email. Please try again.");
            }
            String messageId = extractId(response.getBody());
            log.info("Sent email '{}' via Resend (from='{}', to='{}', id={})",
                    effectiveSubject, fromEmail.trim(), deliveryTarget, messageId);
        } catch (HttpStatusCodeException exception) {
            log.error("Resend API error sending '{}' (from='{}', to='{}', HTTP {}): {}",
                    effectiveSubject, fromEmail.trim(), deliveryTarget,
                    exception.getStatusCode(), exception.getResponseBodyAsString(), exception);
            throw new BadRequestException("We could not send the verification email. Please try again.");
        } catch (BadRequestException exception) {
            throw exception;
        } catch (Exception exception) {
            log.error("Failed to reach Resend API while sending '{}' (from='{}', to='{}')",
                    effectiveSubject, fromEmail.trim(), deliveryTarget, exception);
            throw new BadRequestException("Email service is temporarily unavailable. Please try again.");
        }
    }

    private String extractId(String body) {
        if (body == null || body.isBlank()) {
            return "unknown";
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            return node.path("id").asText("unknown");
        } catch (Exception ignored) {
            return "unknown";
        }
    }

    private static String escapeHtml(String value) {
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
