package com.nawiri.rentpesa.engine.security;

import com.nawiri.rentpesa.engine.entity.Token;
import com.nawiri.rentpesa.engine.repository.TokenRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Ends the session the caller is signing out of.
 *
 * It used to revoke exactly the access token it was handed, and nothing else.
 * The refresh token issued alongside it was not stored anywhere, so there was
 * nothing to revoke - and it went on exchanging itself for new access tokens
 * for its whole seven-day life. Someone signing out on a shared computer was
 * told they had signed out, and had not.
 *
 * Now a sign-in records both tokens against one sessionid (V11), and signing
 * out revokes every row that shares it. Other sessions on the same account -
 * the owner's phone, the app - are deliberately untouched: being signed out of
 * everything because you closed a browser on one machine is its own bug, and
 * one this codebase already fixed once.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LogoutService implements LogoutHandler {

    private final TokenRepository tokenRepository;
    private final TransactionTemplate transactionTemplate;

    @Override
    public void logout(
            HttpServletRequest request,
            HttpServletResponse response,
            Authentication authentication
    ) {
        final String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return;
        }
        final String jwt = authHeader.substring(7);

        Token presented = tokenRepository.findByToken(jwt).orElse(null);
        if (presented == null) {
            // Nothing on record: already signed out, or never ours. Clearing
            // the context is still the right answer for this request.
            SecurityContextHolder.clearContext();
            return;
        }

        final String sessionId = presented.getSessionid();
        Integer revoked = transactionTemplate.execute(status -> {
            if (sessionId == null || sessionId.isBlank()) {
                // Written before V11, so it has no session and no stored
                // refresh token to pair with. Revoking the row is all there is
                // to do, and all that is needed.
                presented.setExpired(true);
                presented.setRevoked(true);
                tokenRepository.save(presented);
                return 1;
            }
            // Lock first. A refresh in flight holds this lock until its new
            // access token is committed; the update below is a new statement
            // with a fresh view, so it sees that token and ends it too.
            tokenRepository.lockSession(sessionId);
            return tokenRepository.revokeSession(sessionId);
        });

        log.info("Signed out session {} for account {} ({} token(s) revoked)",
                sessionId == null ? "(pre-V11)" : sessionId,
                presented.getUser() == null ? "?" : presented.getUser().getId(),
                revoked);

        SecurityContextHolder.clearContext();
    }
}
