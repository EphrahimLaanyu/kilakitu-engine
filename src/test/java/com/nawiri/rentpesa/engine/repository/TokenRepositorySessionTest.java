package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.entity.Token;
import com.nawiri.rentpesa.engine.entity.TokenType;
import com.nawiri.rentpesa.engine.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the queries that decide whether somebody is still signed in.
 *
 * Signing out revokes every token row sharing a sessionid, so "is this
 * session alive?" and "which sessions are alive?" have to be exactly right.
 * Two specific mistakes are pinned here:
 *
 *  1. {@code findAllValidTokenByUser} once joined its conditions with OR -
 *     {@code (expired = false or revoked = false)} - which reported a REVOKED
 *     token as valid whenever its expired flag happened to be false. It was
 *     harmless only because every writer set both flags together.
 *
 *  2. Session counting must count sessions, not rows. A sign-in writes two
 *     rows now, so counting rows would silently halve how many devices a
 *     customer may stay signed in on.
 */
@DataJpaTest
class TokenRepositorySessionTest {

    @Autowired
    private TokenRepository tokenRepository;

    @Autowired
    private UserRepository userRepository;

    private User account;

    @BeforeEach
    void setUp() {
        account = userRepository.save(User.builder()
                .name("Session Test")
                .email("session@test.invalid")
                .phone("254700000900")
                .password("irrelevant")
                .role(Role.USER)
                .lipamdogomdogo(0)
                .status(1)
                .build());
    }

    private Token token(String value, TokenType type, String sessionId,
                        boolean revoked, boolean expired) {
        return tokenRepository.save(Token.builder()
                .user(account)
                .token(value)
                .tokentype(type)
                .sessionid(sessionId)
                .revoked(revoked)
                .expired(expired)
                .build());
    }

    @Test
    @DisplayName("a revoked token is not valid, even when its expired flag is false")
    void revokedIsNotValidRegardlessOfTheExpiredFlag() {
        token("revoked-only", TokenType.BEARER, "s1", true, false);

        // With the old OR condition this came back as one valid token, and
        // anything asking "is this account still signed in anywhere?" was
        // told yes.
        assertThat(tokenRepository.findAllValidTokenByUser(account.getId())).isEmpty();
    }

    @Test
    @DisplayName("an expired token is not valid, even when its revoked flag is false")
    void expiredIsNotValidRegardlessOfTheRevokedFlag() {
        token("expired-only", TokenType.BEARER, "s1", false, true);

        assertThat(tokenRepository.findAllValidTokenByUser(account.getId())).isEmpty();
    }

    @Test
    @DisplayName("a token with neither flag set is valid")
    void liveTokenIsValid() {
        token("live", TokenType.BEARER, "s1", false, false);

        assertThat(tokenRepository.findAllValidTokenByUser(account.getId())).hasSize(1);
    }

    @Test
    @DisplayName("both tokens from one sign-in are found by their session")
    void sessionReturnsBothTokens() {
        token("access", TokenType.BEARER, "session-aaa", false, false);
        token("refresh", TokenType.REFRESH, "session-aaa", false, false);
        token("other-device", TokenType.BEARER, "session-bbb", false, false);

        var session = tokenRepository.findAllBySessionid("session-aaa");

        // This is what signing out revokes. If it ever returns only the access
        // token, the refresh token outlives the sign-out, which is the whole
        // bug V11 exists to close.
        assertThat(session).hasSize(2);
        assertThat(session).extracting(t -> t.getTokentype())
                .containsExactlyInAnyOrder(TokenType.BEARER, TokenType.REFRESH);
    }

    @Test
    @DisplayName("live sessions are counted as sessions, not as token rows")
    void sessionsAreCountedNotRows() {
        // Two devices, two rows each.
        token("a-access", TokenType.BEARER, "session-aaa", false, false);
        token("a-refresh", TokenType.REFRESH, "session-aaa", false, false);
        token("b-access", TokenType.BEARER, "session-bbb", false, false);
        token("b-refresh", TokenType.REFRESH, "session-bbb", false, false);

        assertThat(tokenRepository.findLiveSessionIdsNewestFirst(account.getId()))
                .as("four rows, but two devices")
                .containsExactlyInAnyOrder("session-aaa", "session-bbb");
    }

    @Test
    @DisplayName("a signed-out session disappears from the live list, and others do not")
    void revokingOneSessionLeavesTheOthers() {
        token("a-access", TokenType.BEARER, "session-aaa", true, true);
        token("a-refresh", TokenType.REFRESH, "session-aaa", true, true);
        token("b-access", TokenType.BEARER, "session-bbb", false, false);
        token("b-refresh", TokenType.REFRESH, "session-bbb", false, false);

        assertThat(tokenRepository.findLiveSessionIdsNewestFirst(account.getId()))
                .containsExactly("session-bbb");
    }

    @Test
    @DisplayName("the live access token of a session can be found on its own, to retire it on refresh")
    void findsTheLiveAccessTokenOfASession() {
        token("access", TokenType.BEARER, "session-aaa", false, false);
        token("refresh", TokenType.REFRESH, "session-aaa", false, false);
        token("old-access", TokenType.BEARER, "session-aaa", true, true);

        var live = tokenRepository.findLiveBySessionAndType("session-aaa", TokenType.BEARER);

        assertThat(live).hasSize(1);
        assertThat(live.get(0).getToken()).isEqualTo("access");
    }

    @Test
    @DisplayName("sessions with no id are left out of the live list rather than grouped together")
    void nullSessionIdsAreNotGroupedAsOneSession() {
        // Rows written before V11 carry no sessionid. Counting them as a
        // single shared session would make several old tokens look like one
        // device, and revoking "that session" would hit all of them.
        token("legacy-1", TokenType.BEARER, null, false, false);
        token("legacy-2", TokenType.BEARER, null, false, false);
        token("current", TokenType.BEARER, "session-aaa", false, false);

        assertThat(tokenRepository.findLiveSessionIdsNewestFirst(account.getId()))
                .containsExactly("session-aaa");
        // They are still live tokens, and the filter still honours them.
        assertThat(tokenRepository.findAllValidTokenByUser(account.getId())).hasSize(3);
    }


    @Test
    @DisplayName("a refresh token for a long email address can be stored")
    void longTokenFits() {
        // The column was varchar(255). A refresh token passes that from about
        // 38 characters of email, and sign-in answered 500 for those customers.
        String jwtSized = "x".repeat(1200);
        token(jwtSized, TokenType.REFRESH, "session-long", false, false);
        tokenRepository.flush();

        assertThat(tokenRepository.findByToken(jwtSized)).isPresent();
    }

    @Test
    @DisplayName("signing out a session revokes every row in it, and only that session")
    void revokeSessionEndsOnlyThatSession() {
        token("a-access", TokenType.BEARER, "session-aaa", false, false);
        token("a-refresh", TokenType.REFRESH, "session-aaa", false, false);
        token("b-access", TokenType.BEARER, "session-bbb", false, false);
        tokenRepository.flush();

        tokenRepository.lockSession("session-aaa");
        assertThat(tokenRepository.revokeSession("session-aaa")).isEqualTo(2);

        assertThat(tokenRepository.findLiveSessionIdsNewestFirst(account.getId()))
                .containsExactly("session-bbb");
    }

    @Test
    @DisplayName("a refresh retires the session's access token and keeps its refresh token")
    void revokeLiveInSessionTouchesOnlyThatKind() {
        token("a-access", TokenType.BEARER, "session-aaa", false, false);
        token("a-refresh", TokenType.REFRESH, "session-aaa", false, false);
        tokenRepository.flush();

        assertThat(tokenRepository.revokeLiveInSession("session-aaa", TokenType.BEARER)).isEqualTo(1);

        assertThat(tokenRepository.findLiveBySessionAndType("session-aaa", TokenType.BEARER)).isEmpty();
        assertThat(tokenRepository.findLiveBySessionAndType("session-aaa", TokenType.REFRESH)).hasSize(1);
    }

    @Test
    @DisplayName("the live check reads the row as it is now, not as it was loaded")
    void countLiveByIdSeesARevocation() {
        Token refresh = token("a-refresh", TokenType.REFRESH, "session-aaa", false, false);
        tokenRepository.flush();
        assertThat(tokenRepository.countLiveById(refresh.getId())).isEqualTo(1);

        // A sign-out elsewhere. The entity held in `refresh` still says live;
        // the refresh path must not trust it.
        tokenRepository.revokeSession("session-aaa");

        assertThat(tokenRepository.countLiveById(refresh.getId())).isZero();
    }
}
