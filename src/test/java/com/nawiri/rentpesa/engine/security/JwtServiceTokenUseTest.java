package com.nawiri.rentpesa.engine.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the one thing that separates a refresh token from every other token
 * this service issues.
 *
 * Before the {@code use} claim existed, each token was an indistinguishable
 * JWT - same signing key, same subject, only the expiry differed - and the
 * refresh endpoint accepted any of them. That meant an access token could be
 * exchanged for a fresh access token, and so could the challenge token that
 * {@code startLoginChallenge} issues BEFORE the SMS code is checked: password
 * without the code would have become a full session the moment two-factor was
 * switched on.
 *
 * If someone later adds a token kind and forgets this claim, these tests fail
 * rather than quietly widening what the refresh endpoint accepts.
 */
class JwtServiceTokenUseTest {

    private JwtService jwtService;
    private UserDetails account;

    @BeforeEach
    void setUp() {
        jwtService = new JwtService();
        // A throwaway signing key, long enough for HS256. Nothing here reaches
        // a database or a real account.
        String key = Base64.getEncoder().encodeToString(
                "test-only-signing-key-wide-enough-for-hmac-sha256".getBytes());
        ReflectionTestUtils.setField(jwtService, "secretKey", key);
        ReflectionTestUtils.setField(jwtService, "jwtExpiration", 60_000L);
        ReflectionTestUtils.setField(jwtService, "refreshExpiration", 120_000L);

        account = new User("someone@example.invalid", "irrelevant", List.of());
    }

    @Test
    @DisplayName("a refresh token is recognised as one")
    void refreshTokenIsRecognised() {
        String refresh = jwtService.generateRefreshToken(account);

        assertThat(jwtService.isRefreshToken(refresh)).isTrue();
    }

    @Test
    @DisplayName("an ACCESS token is not accepted as a refresh token")
    void accessTokenIsNotARefreshToken() {
        String access = jwtService.generateToken(account);

        // The whole point. If this ever returns true, any signed-in client can
        // keep renewing itself past a sign-out.
        assertThat(jwtService.isRefreshToken(access)).isFalse();
    }

    @Test
    @DisplayName("both token kinds still identify the same account")
    void bothKindsCarryTheSubject() {
        assertThat(jwtService.extractUsername(jwtService.generateToken(account)))
                .isEqualTo("someone@example.invalid");
        assertThat(jwtService.extractUsername(jwtService.generateRefreshToken(account)))
                .isEqualTo("someone@example.invalid");
    }

    @Test
    @DisplayName("a refresh token is still a valid token for its own account")
    void refreshTokenRemainsValid() {
        String refresh = jwtService.generateRefreshToken(account);

        assertThat(jwtService.isTokenValid(refresh, account)).isTrue();
    }

    @Test
    @DisplayName("rubbish is not a refresh token, and does not throw")
    void malformedInputIsRejectedQuietly() {
        // The refresh endpoint is reachable without signing in, so this is
        // called on whatever a stranger sends.
        for (String rubbish : new String[]{"", "   ", "not.a.jwt", "a.b.c",
                "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ4In0.wrong-signature"}) {
            assertThat(jwtService.isRefreshToken(rubbish))
                    .as("input %s", rubbish)
                    .isFalse();
        }
    }

    @Test
    @DisplayName("a token signed with a different key is not a refresh token")
    void foreignlySignedTokenIsRejected() {
        JwtService other = new JwtService();
        ReflectionTestUtils.setField(other, "secretKey",
                Base64.getEncoder().encodeToString(
                        "a-completely-different-key-also-wide-enough-here".getBytes()));
        ReflectionTestUtils.setField(other, "refreshExpiration", 120_000L);

        String foreign = other.generateRefreshToken(account);

        // It carries the right claim, but it was not signed by us.
        assertThat(jwtService.isRefreshToken(foreign)).isFalse();
    }

    @Test
    @DisplayName("tokens issued before this claim existed are not treated as refresh tokens")
    void legacyTokensAreNotRefreshTokens() {
        // Simulates the old generateRefreshToken, which set no claims at all.
        // Everyone holding one is asked to sign in again once. That is the safe
        // direction: the alternative is letting an unmarked token through,
        // which is exactly the hole being closed.
        String legacy = jwtService.generateToken(account);

        assertThat(jwtService.isRefreshToken(legacy)).isFalse();
    }


    @Test
    @DisplayName("a refresh token for the longest email an account can have fits the token column")
    void refreshTokenFitsTheColumn() throws Exception {
        String longest = "a".repeat(243) + "@example.com";   // 255, the email column's limit
        String refresh = jwtService.generateRefreshToken(new User(longest, "irrelevant", List.of()));

        int column = com.nawiri.rentpesa.engine.entity.Token.class.getField("token")
                .getAnnotation(jakarta.persistence.Column.class).length();
        assertThat(refresh.length())
                .as("refresh token length vs tbl_token.token")
                .isLessThan(column);
    }
}
