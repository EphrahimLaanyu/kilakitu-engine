package com.nawiri.rentpesa.engine.security;

import com.nawiri.rentpesa.engine.repository.TokenRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * OncePerRequestFilter - Triggered on each request
 */
@Component
@Slf4j
@RequiredArgsConstructor // creates constructor using any final field
public class AuthenticationFilter extends OncePerRequestFilter {
    private final JwtService jwtService;
    private final UserDetailsService userDetailsService;
    private final TokenRepository tokenRepository;

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        // get bearer token
        final String authHeader = request.getHeader("Authorization");
        final String jwt;
        final String userEmail;

        // validate bearer token
        if (authHeader == null || !authHeader.startsWith("Bearer ")){
            filterChain.doFilter(request, response); // pass request to next filter and return
            return;
        }

        // extract token and email from authentication header
        jwt = authHeader.substring(7);

        // A token that cannot be parsed is simply not a caller we know. Letting
        // the parser throw here turned every stale, truncated or forged token
        // into a 500 that echoed the JWT library's own error text back to
        // whoever sent it. Nothing was ever granted, but a bot spraying old
        // tokens could fill the logs with server errors and hide a real one.
        try {
            userEmail = jwtService.extractUsername(jwt);
        } catch (Exception unreadable) {
            log.debug("Ignoring an unreadable bearer token: {}", unreadable.getMessage());
            filterChain.doFilter(request, response);
            return;
        }

        // check if user is authenticated, if yes we do not have to get username from db and validate token
        if (userEmail != null && SecurityContextHolder.getContext().getAuthentication() == null) {
            try {
                UserDetails userDetails = this.userDetailsService.loadUserByUsername(userEmail);
                // check if token valid
                // Must be a live ACCESS token. The type check is what stops a
                // refresh token being used as one: both are JWTs signed with
                // the same key and would otherwise pass every check here, and
                // a refresh token lives seven days against an access token's
                // one.
                var isTokenValid = tokenRepository.findByToken(jwt)
                        .map(t -> !t.isExpired() && !t.isRevoked()
                                && t.getTokentype() == com.nawiri.rentpesa.engine.entity.TokenType.BEARER)
                        .orElse(false);
                // A disabled (removed) account is refused even with an unexpired token.
                if (jwtService.isTokenValid(jwt, userDetails) && isTokenValid && userDetails.isEnabled()) {
                    // token valid, update security context and send request to servlet dispatcher
                    UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                            userDetails,
                            null,
                            userDetails.getAuthorities()
                    );
                    authToken.setDetails(
                            new WebAuthenticationDetailsSource().buildDetails(request)
                    );
                    SecurityContextHolder.getContext().setAuthentication(authToken);
                }
            } catch (Exception rejected) {
                // Expired signature, unknown account, revoked token: all mean the
                // same thing to the rest of the chain, which answers 403.
                log.debug("Rejecting a bearer token: {}", rejected.getMessage());
            }
        }
        // user authenticated, pass to next filter
        filterChain.doFilter(request, response);
    }
}
