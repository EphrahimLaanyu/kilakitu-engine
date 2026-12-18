package com.nawiri.rentpesa.engine.serviceimpl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nawiri.rentpesa.engine.exception.BadCredentialsException;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@Slf4j
public class GoogleTokenVerifier {

    private static final Set<String> VALID_ISSUERS = Set.of(
            "https://accounts.google.com",
            "accounts.google.com"
    );

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final Set<String> allowedClientIds;
    private final String tokenInfoUrl;

    public GoogleTokenVerifier(
            RestTemplate restTemplate,
            ObjectMapper objectMapper,
            @Value("${google.auth.client-id:}") String clientIds,
            @Value("${google.auth.token-info-url:https://oauth2.googleapis.com/tokeninfo}") String tokenInfoUrl
    ) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.allowedClientIds = Arrays.stream((clientIds == null ? "" : clientIds).split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        this.tokenInfoUrl = (tokenInfoUrl == null || tokenInfoUrl.isBlank())
                ? "https://oauth2.googleapis.com/tokeninfo"
                : tokenInfoUrl.trim();
    }

    public GoogleUserInfo verify(String idToken) {
        if (allowedClientIds.isEmpty()) {
            log.error("Google Sign-In attempted but GOOGLE_CLIENT_ID is not configured");
            throw new BadRequestException("Google Sign-In is not configured on the server.");
        }
        if (idToken == null || idToken.isBlank()) {
            throw new BadRequestException("Google ID token is required.");
        }

        String responseBody;
        try {
            ResponseEntity<String> response = restTemplate.getForEntity(
                    tokenInfoUrl + "?id_token={idToken}",
                    String.class,
                    idToken.trim()
            );
            responseBody = response.getBody();
        } catch (HttpStatusCodeException ex) {
            log.warn("Google token verification rejected with HTTP {}", ex.getStatusCode().value());
            throw new BadCredentialsException("Invalid or expired Google token.");
        } catch (RestClientException ex) {
            log.error("Google token verification failed due to client/network error: {}", ex.getClass().getSimpleName());
            throw new BadRequestException("Could not verify Google sign-in right now. Please try again.");
        }

        return parseAndValidate(responseBody, Instant.now());
    }

    GoogleUserInfo parseAndValidate(String jsonBody, Instant now) {
        if (jsonBody == null || jsonBody.isBlank()) {
            throw new BadCredentialsException("Invalid Google token response.");
        }

        JsonNode payload;
        try {
            payload = objectMapper.readTree(jsonBody);
        } catch (Exception ex) {
            log.warn("Google tokeninfo returned unreadable JSON: {}", ex.getClass().getSimpleName());
            throw new BadCredentialsException("Invalid Google token response.");
        }

        if (payload == null || !payload.isObject()) {
            throw new BadCredentialsException("Invalid Google token response.");
        }

        String aud = textValue(payload, "aud");
        if (aud.isEmpty() || !allowedClientIds.contains(aud)) {
            log.warn("Google token rejected due to audience mismatch");
            throw new BadCredentialsException("Google token was not issued for this application.");
        }

        String iss = textValue(payload, "iss");
        if (!VALID_ISSUERS.contains(iss)) {
            log.warn("Google token rejected due to unexpected issuer");
            throw new BadCredentialsException("Invalid Google token issuer.");
        }

        String expRaw = textValue(payload, "exp");
        if (expRaw.isEmpty()) {
            throw new BadCredentialsException("Google token is missing expiration.");
        }
        try {
            long expEpochSeconds = Long.parseLong(expRaw);
            if (expEpochSeconds <= now.getEpochSecond()) {
                throw new BadCredentialsException("Google token has expired.");
            }
        } catch (NumberFormatException ex) {
            throw new BadCredentialsException("Google token has invalid expiration.");
        }

        if (!isEmailVerified(payload.get("email_verified"))) {
            throw new BadCredentialsException("Your Google account email address is not verified.");
        }

        String email = textValue(payload, "email").toLowerCase(Locale.ROOT);
        if (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            throw new BadCredentialsException("Google token does not contain a valid email address.");
        }

        String sub = textValue(payload, "sub");
        String givenName = textValue(payload, "given_name");
        String familyName = textValue(payload, "family_name");
        String rawName = textValue(payload, "name");

        if (givenName.isEmpty() && !rawName.isEmpty()) {
            String[] parts = rawName.split("\\s+", 2);
            givenName = parts[0];
            if (familyName.isEmpty() && parts.length > 1) {
                familyName = parts[1].trim();
            }
        }

        if (givenName.isEmpty()) {
            int atIdx = email.indexOf('@');
            givenName = atIdx > 0 ? email.substring(0, atIdx) : "User";
        }

        String fullName = !rawName.isEmpty()
                ? rawName
                : (givenName + (familyName.isEmpty() ? "" : " " + familyName)).trim();

        return new GoogleUserInfo(sub, email, givenName, familyName, fullName);
    }

    private static String textValue(JsonNode payload, String field) {
        JsonNode node = payload.get(field);
        if (node == null || node.isNull()) {
            return "";
        }
        return node.asText("").trim();
    }

    private static boolean isEmailVerified(JsonNode node) {
        if (node == null || node.isNull()) {
            return false;
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        return "true".equalsIgnoreCase(node.asText("").trim());
    }

    public record GoogleUserInfo(
            String sub,
            String email,
            String firstName,
            String lastName,
            String fullName
    ) {
    }
}
