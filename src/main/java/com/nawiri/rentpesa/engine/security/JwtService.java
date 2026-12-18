package com.nawiri.rentpesa.engine.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.io.DecodingException;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

@Service
public class JwtService {
    private static final int MIN_SECRET_BYTES = 32; // 256 bits required for HMAC-SHA256

    @Value("${application.security.jwt.secret-key}")
    private String secretKey;

    @Value("${application.security.jwt.expiration}")
    private long jwtExpiration;

    @Value("${application.security.jwt.refresh-token.expiration}")
    private long refreshExpiration;

    /**
     * Fails fast on startup if JWT_SECRET is missing, blank, or shorter than
     * 256 bits, or if token expirations are not positive.
     */
    @PostConstruct
    public void validateConfiguration() {
        resolveSecretBytes();
        if (jwtExpiration <= 0) {
            throw new IllegalStateException("JWT_EXPIRATION_MS must be a positive number");
        }
        if (refreshExpiration <= 0) {
            throw new IllegalStateException("JWT_REFRESH_EXPIRATION_MS must be a positive number");
        }
    }

    public String extractUsername(String token){
        return extractClaim(token, Claims::getSubject);
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = extractAllClaims(token);
        return claimsResolver.apply(claims);
    }

    public String generateToken(UserDetails userDetails) {
        return generateToken(new HashMap<>(), userDetails);
    }

    public String generateToken(
            Map<String, Object> extraClaims,
            UserDetails userDetails
    ) {
        return buildToken(extraClaims, userDetails, jwtExpiration);
    }

    private String buildToken(
            Map<String, Object> extraClaims,
            UserDetails userDetails,
            long expiration
    ) {
        return Jwts
                .builder()
                .setClaims(extraClaims)
                .setSubject(userDetails.getUsername())
                // A unique id per token.
                //
                // Without it the only thing separating two tokens for the same
                // person is the issued-at second, so signing in twice inside one
                // second produced byte-identical tokens. The token column is
                // unique, so the second one failed to save and the customer got
                // "That change conflicts with something already saved" - which
                // happened simply by verifying an email and signing straight in.
                .setId(java.util.UUID.randomUUID().toString())
                .setIssuedAt(new Date(System.currentTimeMillis()))
                .setExpiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(getSignInKey(), SignatureAlgorithm.HS256)
                .compact();
    }

    // get claims
    private Claims extractAllClaims(String token) {
        return Jwts
                .parserBuilder()
                .setSigningKey(getSignInKey())
                .build()
                .parseClaimsJws(token)
                .getBody();
    }

    private Key getSignInKey() {
        return Keys.hmacShaKeyFor(resolveSecretBytes());
    }

    private byte[] resolveSecretBytes() {
        if (secretKey == null || secretKey.isBlank()) {
            throw new IllegalStateException(
                    "JWT_SECRET is missing or blank. Set JWT_SECRET to a strong random key "
                            + "(at least 32 bytes / 256 bits, e.g. generated with `openssl rand -base64 32`)."
            );
        }
        String trimmed = secretKey.trim();
        byte[] keyBytes;
        try {
            byte[] decoded = Decoders.BASE64.decode(trimmed);
            keyBytes = decoded.length >= MIN_SECRET_BYTES
                    ? decoded
                    : trimmed.getBytes(StandardCharsets.UTF_8);
        } catch (DecodingException | IllegalArgumentException notBase64) {
            keyBytes = trimmed.getBytes(StandardCharsets.UTF_8);
        }
        if (keyBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "JWT_SECRET is too short (" + keyBytes.length + " bytes). HMAC-SHA256 requires at least "
                            + MIN_SECRET_BYTES + " bytes (256 bits). Generate one with `openssl rand -base64 32`."
            );
        }
        return keyBytes;
    }

    public boolean isTokenValid(String token, UserDetails userDetails) {
        final String username = extractUsername(token);
        return (username.equals(userDetails.getUsername())) && !isTokenExpired(token);
    }

    private boolean isTokenExpired(String token) {
        return extractExpiration(token).before(new Date());
    }

    private Date extractExpiration(String token) {
        return extractClaim(token, Claims::getExpiration);
    }

    /** Claim name marking what a token is for. See {@link #isRefreshToken}. */
    public static final String TOKEN_USE_CLAIM = "use";
    /** Value of {@link #TOKEN_USE_CLAIM} on a token that may be exchanged for a new session. */
    public static final String USE_REFRESH = "refresh";

    public String generateRefreshToken(
            UserDetails userDetails
    ) {
        // Marked so it cannot be confused with an access token.
        var claims = new HashMap<String, Object>();
        claims.put(TOKEN_USE_CLAIM, USE_REFRESH);
        return buildToken(claims, userDetails, refreshExpiration);
    }

    /**
     * True only for a token minted by {@link #generateRefreshToken}.
     */
    public boolean isRefreshToken(String token) {
        try {
            return USE_REFRESH.equals(extractClaim(token, claims -> claims.get(TOKEN_USE_CLAIM, String.class)));
        } catch (Exception malformed) {
            return false;
        }
    }

}
