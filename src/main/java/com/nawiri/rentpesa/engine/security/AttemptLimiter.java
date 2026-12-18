package com.nawiri.rentpesa.engine.security;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Counts failed attempts against a key and locks it out for a while.
 *
 * Sign-in, password reset and verification were all unlimited: an attacker
 * could try passwords or six-digit codes as fast as the server would answer.
 *
 * <h2>Why this moved into the database</h2>
 * It was a map inside one JVM. Two engines each keep their own count, so six
 * attempts becomes twelve - and an attacker locked out on one instance simply
 * lands on the other, which a load balancer arranges for them automatically.
 *
 * <h2>What that cost, and how it is paid back</h2>
 * The original was right that the point is to shed load, not to record it, and
 * a database write per failed attempt is the opposite of shedding load. So
 * lockouts this instance already knows about are cached in memory: meeting a
 * lockout again is free and never touches the database. The database is
 * consulted to <em>discover</em> a lockout, not to keep meeting one.
 *
 * The cache is trusted for {@link #CACHE_TRUST} and no longer, so a lockout
 * cleared on another instance is not still enforced here a quarter of an hour
 * later.
 *
 * <h2>When the database is unhappy</h2>
 * {@link #isBlocked} fails <em>open</em> and {@link #recordFailure} fails
 * quiet. A limiter that locks every customer out of the shop the moment the
 * database hiccups is worse than one that briefly stops counting - and a
 * sign-in cannot succeed without the database anyway, so nothing gets through
 * that would otherwise have been refused.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AttemptLimiter {

    /** How many failures before the key is locked. */
    private static final int MAX_ATTEMPTS = 6;

    /** How long a locked key stays locked. */
    private static final Duration LOCKOUT = Duration.ofMinutes(15);

    /** Rows untouched for longer than this are purged. */
    static final Duration IDLE_EVICTION = Duration.ofHours(1);

    /**
     * How long this instance believes its own cached lockout before asking the
     * database again. A minute: an attacker hammering one account generates one
     * read a minute rather than one per request, and nobody is locked out more
     * than a minute longer than they should be.
     */
    static final Duration CACHE_TRUST = Duration.ofMinutes(1);

    private final NamedParameterJdbcTemplate jdbc;

    /**
     * Disabled by default for local/non-prod development so testing does not
     * hit 15-minute lockouts. Enabled automatically under the 'prod' profile
     * (see application.yml).
     */
    @Value("${app.auth.attempt-limiter.enabled:false}")
    private boolean enabled;

    /**
     * Lockouts this instance has seen. Only ever holds keys that ARE locked, so
     * it can never invent a lockout - the worst it can do is believe one for a
     * little after it ended, which CACHE_TRUST bounds.
     */
    private final Map<String, CachedLockout> knownLockouts = new ConcurrentHashMap<>();

    /** When the lockout ends, and when this instance must re-check it. */
    private record CachedLockout(Instant until, Instant trustedUntil) {
        static CachedLockout of(Instant until) {
            return new CachedLockout(until, Instant.now().plus(CACHE_TRUST));
        }

        boolean usableAt(Instant now) {
            return until.isAfter(now) && trustedUntil.isAfter(now);
        }
    }

    /**
     * Records a failure, locking the key once it has failed too often.
     *
     * One statement, because two would race: read-then-write lets two instances
     * both see five failures and both write six, so the sixth attempt is never
     * the one that locks. The insert-or-increment happens inside the database,
     * where the row is held for the duration.
     *
     * An expired lockout resets the count to one rather than continuing, or a
     * key locked once would be locked again by its very next mistake, forever.
     */
    public void recordFailure(String key) {
        if (!enabled) {
            return;
        }
        String id = hash(key);
        Timestamp now = Timestamp.from(Instant.now());
        Timestamp until = Timestamp.from(Instant.now().plus(LOCKOUT));

        String sql =
            "INSERT INTO tbl_login_attempt AS a (attemptkey, failures, lastseen, lockeduntil) " +
            "VALUES (:key, 1, :now, NULL) " +
            "ON CONFLICT (attemptkey) DO UPDATE SET " +
            "  failures = CASE WHEN a.lockeduntil IS NOT NULL AND a.lockeduntil <= :now " +
            "                  THEN 1 ELSE a.failures + 1 END, " +
            "  lockeduntil = CASE " +
            "      WHEN (CASE WHEN a.lockeduntil IS NOT NULL AND a.lockeduntil <= :now " +
            "                 THEN 1 ELSE a.failures + 1 END) >= :max THEN :until " +
            "      WHEN a.lockeduntil IS NOT NULL AND a.lockeduntil <= :now THEN NULL " +
            "      ELSE a.lockeduntil END, " +
            "  lastseen = :now " +
            "RETURNING failures, lockeduntil";

        try {
            Map<String, Object> row = jdbc.queryForMap(sql, new MapSqlParameterSource()
                    .addValue("key", id)
                    .addValue("now", now)
                    .addValue("max", MAX_ATTEMPTS)
                    .addValue("until", until));

            Timestamp lockedUntil = (Timestamp) row.get("lockeduntil");
            if (lockedUntil != null) {
                knownLockouts.put(id, CachedLockout.of(lockedUntil.toInstant()));
                Number failures = (Number) row.get("failures");
                if (failures != null && failures.intValue() == MAX_ATTEMPTS) {
                    log.warn("Locked out '{}' for {} minutes after {} failed attempts",
                            mask(key), LOCKOUT.toMinutes(), MAX_ATTEMPTS);
                }
            }
        } catch (RuntimeException exception) {
            // Swallowed on purpose. This runs on the failure path of a sign-in
            // that has already failed; turning a wrong password into a 500
            // tells the customer nothing and an attacker plenty.
            log.error("Could not record a failed attempt for '{}'", mask(key), exception);
        }
    }

    /** True when this key is locked out and should be refused outright. */
    public boolean isBlocked(String key) {
        if (!enabled) {
            return false;
        }
        return lockedUntil(key) != null;
    }

    /** Minutes the caller must wait, for the message shown to them. */
    public long minutesRemaining(String key) {
        if (!enabled) {
            return 0;
        }
        Instant until = lockedUntil(key);
        if (until == null) {
            return 0;
        }
        return Math.max(Duration.between(Instant.now(), until).toMinutes(), 1);
    }

    /** Clears the counter after a success. */
    public void recordSuccess(String key) {
        String id = hash(key);
        knownLockouts.remove(id);
        if (!enabled) {
            return;
        }
        try {
            jdbc.update("DELETE FROM tbl_login_attempt WHERE attemptkey = :key",
                    new MapSqlParameterSource("key", id));
        } catch (RuntimeException exception) {
            log.error("Could not clear the attempt counter for '{}'", mask(key), exception);
        }
    }

    /** Drops rows nobody has touched in an hour. Called by the maintenance job. */
    public int purgeIdle() {
        Timestamp cutoff = Timestamp.from(Instant.now().minus(IDLE_EVICTION));
        Timestamp now = Timestamp.from(Instant.now());
        knownLockouts.entrySet().removeIf(entry -> !entry.getValue().usableAt(Instant.now()));
        return jdbc.update(
                "DELETE FROM tbl_login_attempt " +
                "WHERE lastseen < :cutoff AND (lockeduntil IS NULL OR lockeduntil < :now)",
                new MapSqlParameterSource().addValue("cutoff", cutoff).addValue("now", now));
    }

    /**
     * When this key's lockout ends, or null if it is not locked.
     *
     * The cache answers first whenever the answer is "still locked", which is
     * the case an attacker generates in volume. Everything else asks the
     * database, because another instance may have locked this key a moment ago.
     */
    private Instant lockedUntil(String key) {
        String id = hash(key);
        Instant now = Instant.now();

        CachedLockout cached = knownLockouts.get(id);
        if (cached != null) {
            if (cached.usableAt(now)) {
                return cached.until();
            }
            knownLockouts.remove(id);
        }

        try {
            Timestamp until = jdbc.queryForObject(
                    "SELECT lockeduntil FROM tbl_login_attempt " +
                    "WHERE attemptkey = :key AND lockeduntil > :now",
                    new MapSqlParameterSource().addValue("key", id).addValue("now", Timestamp.from(now)),
                    Timestamp.class);
            if (until == null) {
                return null;
            }
            knownLockouts.put(id, CachedLockout.of(until.toInstant()));
            return until.toInstant();
        } catch (EmptyResultDataAccessException notLocked) {
            return null;
        } catch (RuntimeException exception) {
            // Fails open - see the class comment.
            log.error("Could not read the attempt counter for '{}'; allowing the attempt",
                    mask(key), exception);
            return null;
        }
    }

    /**
     * The stored key: a hash, never the address.
     *
     * This table fills with whatever an attacker types into the sign-in box -
     * other people's email addresses, mostly - and none of that should sit in
     * the database in the clear. Hashing also fixes the length.
     */
    private String hash(String key) {
        String normalised = key == null ? "" : key.trim().toLowerCase();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(normalised.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by every JVM", impossible);
        }
    }

    /** Keeps whole addresses and numbers out of the log. */
    private String mask(String key) {
        String normalised = key == null ? "" : key.trim().toLowerCase();
        if (normalised.length() <= 4) {
            return "***";
        }
        return normalised.substring(0, 2) + "***" + normalised.substring(normalised.length() - 2);
    }
}
