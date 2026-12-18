package com.nawiri.rentpesa.engine.serviceimpl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nawiri.rentpesa.engine.dto.GoogleAuthRequest;
import com.nawiri.rentpesa.engine.exception.BadCredentialsException;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class GoogleTokenVerifierTest {

    private static final String CLIENT_ID = "1234567890-test.apps.googleusercontent.com";
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RestTemplate restTemplate = new RestTemplate();

    private GoogleTokenVerifier verifier() {
        return new GoogleTokenVerifier(
                restTemplate,
                objectMapper,
                CLIENT_ID,
                "https://oauth2.googleapis.com/tokeninfo"
        );
    }

    @Test
    void googleAuthRequestResolvesIdTokenOrCredentialAndDoesNotLeakInToString() {
        GoogleAuthRequest withIdToken = GoogleAuthRequest.builder().idToken("  tok-1  ").build();
        assertEquals("tok-1", withIdToken.resolvedToken());
        assertFalse(withIdToken.toString().contains("tok-1"));

        GoogleAuthRequest withCredential = GoogleAuthRequest.builder().credential("  cred-2  ").build();
        assertEquals("cred-2", withCredential.resolvedToken());
        assertFalse(withCredential.toString().contains("cred-2"));

        GoogleAuthRequest empty = new GoogleAuthRequest();
        assertNull(empty.resolvedToken());
    }

    @Test
    void verifyFailsFastWhenClientIdMissingOrTokenBlank() {
        GoogleTokenVerifier unconfigured = new GoogleTokenVerifier(restTemplate, objectMapper, "", "");
        assertThrows(BadRequestException.class, () -> unconfigured.verify("some-token"));

        GoogleTokenVerifier configured = verifier();
        assertThrows(BadRequestException.class, () -> configured.verify("   "));
        assertThrows(BadRequestException.class, () -> configured.verify(null));
    }

    @Test
    void parseAndValidateAcceptsValidGoogleTokenPayload() {
        Instant now = Instant.ofEpochSecond(1_700_000_000L);
        String json = """
                {
                  "iss": "https://accounts.google.com",
                  "aud": "%s",
                  "sub": "10987654321",
                  "email": "Jane.Doe@Example.com",
                  "email_verified": "true",
                  "given_name": "Jane",
                  "family_name": "Doe",
                  "name": "Jane Doe",
                  "exp": "1700003600"
                }
                """.formatted(CLIENT_ID);

        GoogleTokenVerifier.GoogleUserInfo info = verifier().parseAndValidate(json, now);
        assertEquals("10987654321", info.sub());
        assertEquals("jane.doe@example.com", info.email());
        assertEquals("Jane", info.firstName());
        assertEquals("Doe", info.lastName());
        assertEquals("Jane Doe", info.fullName());
    }

    @Test
    void parseAndValidateSplitsNameWhenGivenAndFamilyNameAbsent() {
        Instant now = Instant.ofEpochSecond(1_700_000_000L);
        String json = """
                {
                  "iss": "accounts.google.com",
                  "aud": "%s",
                  "sub": "sub-2",
                  "email": "shopper@kilakitu.co.ke",
                  "email_verified": true,
                  "name": "Amina Hassan Ali",
                  "exp": "1700003600"
                }
                """.formatted(CLIENT_ID);

        GoogleTokenVerifier.GoogleUserInfo info = verifier().parseAndValidate(json, now);
        assertEquals("Amina", info.firstName());
        assertEquals("Hassan Ali", info.lastName());
        assertEquals("Amina Hassan Ali", info.fullName());
    }

    @Test
    void parseAndValidateRejectsAudienceMismatch() {
        Instant now = Instant.ofEpochSecond(1_700_000_000L);
        String json = """
                {
                  "iss": "https://accounts.google.com",
                  "aud": "other-client.apps.googleusercontent.com",
                  "sub": "123",
                  "email": "user@example.com",
                  "email_verified": "true",
                  "exp": "1700003600"
                }
                """;
        assertThrows(BadCredentialsException.class, () -> verifier().parseAndValidate(json, now));
    }

    @Test
    void parseAndValidateRejectsUnverifiedEmail() {
        Instant now = Instant.ofEpochSecond(1_700_000_000L);
        String json = """
                {
                  "iss": "https://accounts.google.com",
                  "aud": "%s",
                  "sub": "123",
                  "email": "user@example.com",
                  "email_verified": "false",
                  "exp": "1700003600"
                }
                """.formatted(CLIENT_ID);
        assertThrows(BadCredentialsException.class, () -> verifier().parseAndValidate(json, now));
    }

    @Test
    void parseAndValidateRejectsExpiredToken() {
        Instant now = Instant.ofEpochSecond(1_700_005_000L);
        String json = """
                {
                  "iss": "https://accounts.google.com",
                  "aud": "%s",
                  "sub": "123",
                  "email": "user@example.com",
                  "email_verified": "true",
                  "exp": "1700003600"
                }
                """.formatted(CLIENT_ID);
        assertThrows(BadCredentialsException.class, () -> verifier().parseAndValidate(json, now));
    }

    @Test
    void parseAndValidateRejectsInvalidIssuer() {
        Instant now = Instant.ofEpochSecond(1_700_000_000L);
        String json = """
                {
                  "iss": "https://evil.example.com",
                  "aud": "%s",
                  "sub": "123",
                  "email": "user@example.com",
                  "email_verified": "true",
                  "exp": "1700003600"
                }
                """.formatted(CLIENT_ID);
        assertThrows(BadCredentialsException.class, () -> verifier().parseAndValidate(json, now));
    }
}
