package com.nawiri.rentpesa.engine.serviceimpl;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sends transactional SMS through the configured provider.
 *
 * Every caller runs this on a background thread, so a slow or unreachable
 * provider must never be able to hold a checkout open: the timeouts below are
 * deliberately short and every failure is swallowed after logging.
 */
@Service
@Slf4j
public class SmsServiceImpl {

    /**
     * Most texts one phone number may receive per hour / per day, across every
     * kind of message (sign-up code, sign-in code, password reset, orders).
     *
     * Each code type already waits 60 s between sends, but there are three
     * types, so a bot could make the shop text any number ~3 times a minute,
     * all day: harassment for the owner, and every text is paid for. A real
     * customer needs a handful a day at most. Kept in memory (one engine); a
     * restart forgets the counts, which only ever errs towards sending.
     */
    @Value("${sms.max-per-phone-per-hour:6}")
    private int maxPerHour = 6;

    @Value("${sms.max-per-phone-per-day:15}")
    private int maxPerDay = 15;

    private final Map<String, Deque<Long>> sentTo = new ConcurrentHashMap<>();

    /** True if this number may receive another text now; records it if so. */
    boolean allowSend(String phoneNumber) {
        String key = phoneNumber.replaceAll("[^0-9]", "");
        long now = System.currentTimeMillis();
        long hourAgo = now - 3_600_000L;
        long dayAgo = now - 86_400_000L;
        Deque<Long> times = sentTo.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && times.peekFirst() < dayAgo) {
                times.pollFirst();
            }
            long lastHour = times.stream().filter(t -> t >= hourAgo).count();
            if (lastHour >= maxPerHour || times.size() >= maxPerDay) {
                return false;
            }
            times.addLast(now);
        }
        if (sentTo.size() > 50_000) {
            // Bound memory against a flood of random numbers.
            sentTo.entrySet().removeIf(e -> e.getValue().isEmpty() || e.getValue().peekLast() < dayAgo);
        }
        return true;
    }

    private final RestTemplate restTemplate;
    private final String endpoint;
    private final String token;
    private final String senderId;

    public SmsServiceImpl(RestTemplateBuilder restTemplateBuilder,
                          @Value("${sms.endpoint:https://api.mobilesasa.com/v1/send/message}") String endpoint,
                          @Value("${sms.token:}") String token,
                          @Value("${sms.sender-id:KILAKITU}") String senderId) {
        this.restTemplate = restTemplateBuilder
                .setConnectTimeout(Duration.ofSeconds(5))
                .setReadTimeout(Duration.ofSeconds(10))
                .build();
        this.endpoint = endpoint;
        this.token = token;
        this.senderId = senderId;
    }

    public void sendSms(String phoneNumber, String message) {
        if (token == null || token.isBlank()) {
            // Never a reason to fail a checkout. Loud in the log, silent to the customer.
            log.error("SMS_TOKEN is not configured; skipping SMS to {}", maskedPhone(phoneNumber));
            return;
        }

        if (phoneNumber == null || phoneNumber.isBlank()) {
            log.warn("Skipping SMS with no destination number");
            return;
        }

        if (!allowSend(phoneNumber)) {
            log.warn("SMS to {} NOT sent: per-phone limit reached ({} per hour / {} per day). "
                    + "Possible SMS bombing of this number.", maskedPhone(phoneNumber), maxPerHour, maxPerDay);
            return;
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("senderID", senderId);
        requestBody.put("message", message);
        requestBody.put("phone", phoneNumber);

        try {
            ResponseEntity<String> response = restTemplate.exchange(
                    endpoint,
                    HttpMethod.POST,
                    new HttpEntity<>(requestBody, headers),
                    String.class
            );

            // HTTP 200 is not the same as "the provider took it". MobileSasa,
            // like most gateways here, answers 200 with the real outcome in the
            // body: {"status": false, "message": "..."}. Judging by the status
            // code alone wrote "SMS sent" into the log for messages that were
            // refused - which is worse than no log at all, because it sends you
            // looking for the fault somewhere else.
            String body = response.getBody() == null ? "" : response.getBody();
            if (!response.getStatusCode().is2xxSuccessful()) {
                log.warn("SMS to {} refused by the provider: HTTP {} {}",
                        maskedPhone(phoneNumber), response.getStatusCode(), snippet(body));
            } else if (looksRefused(body)) {
                log.warn("SMS to {} accepted by HTTP but REFUSED in the reply: {}",
                        maskedPhone(phoneNumber), snippet(body));
            } else {
                log.info("SMS handed to the provider for {}", maskedPhone(phoneNumber));
            }
        } catch (Exception exception) {
            log.error("SMS to {} could not be delivered", maskedPhone(phoneNumber), exception);
        }
    }

    /**
     * True when the provider's reply says it did not take the message.
     *
     * Deliberately crude: the body is matched as text rather than parsed into a
     * fixed shape, because the one thing a gateway's response format reliably
     * does is change. A false negative here costs a misleading log line; a hard
     * dependency on a field name costs every SMS the day they rename it.
     */
    private static boolean looksRefused(String body) {
        String b = body.toLowerCase();
        return b.contains("\"status\":false") || b.contains("\"status\": false")
            || b.contains("\"success\":false") || b.contains("\"success\": false")
            || b.contains("insufficient") || b.contains("invalid")
            || b.contains("failed") || b.contains("unauthor");
    }

    /** Enough of the reply to diagnose, not enough to fill the log. */
    private static String snippet(String body) {
        String b = body.replaceAll("\\s+", " ").trim();
        return b.length() <= 200 ? b : b.substring(0, 200) + "...";
    }

    /** Keeps whole customer numbers out of the logs. */
    private String maskedPhone(String phone) {
        if (phone == null || phone.length() < 4) {
            return "unknown";
        }
        return "***" + phone.substring(phone.length() - 4);
    }
}
