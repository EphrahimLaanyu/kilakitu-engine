package com.nawiri.rentpesa.engine.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Runs a job on exactly one engine, however many are running.
 *
 * {@code PaymentReconciler} already does this, correctly, with its own private
 * {@code tryLock} / {@code unlock} pair. This is that pattern lifted out so the
 * next job does not have to reimplement it - and the review-request job, which
 * had no lock at all, is the next job.
 *
 * <h2>Why an advisory lock rather than a row</h2>
 * A lock table needs someone to clean up after an instance that dies holding
 * the lock, and that someone is a timeout: either short enough to let a slow
 * job be double-run, or long enough to skip the job for hours after a crash. A
 * Postgres advisory lock is held by the <em>session</em>. If the engine dies,
 * the connection drops and the database releases the lock unaided. There is
 * nothing to clean up and no timeout to tune.
 *
 * <h2>Session, not transaction</h2>
 * {@code pg_try_advisory_xact_lock} is tidier but holds the lock until commit,
 * and these jobs spend their time waiting on Safaricom or an SMS gateway. So
 * the lock is taken and released on one connection, which is why the work
 * happens inside a single {@link ConnectionCallback} - the unlock must run on
 * the same connection as the lock, and any other arrangement leaks the lock
 * onto whichever pooled connection comes next.
 *
 * <h2>What it costs</h2>
 * One pooled connection for as long as the job runs. Worth remembering when
 * sizing {@code DB_POOL_SIZE} on a shop running more than one engine.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class JobLock {

    private final JdbcTemplate jdbc;

    /**
     * Runs the task if this instance can take the named lock.
     *
     * Never waits. An instance that does not get the lock has nothing useful to
     * do with it, because whoever holds it is already doing the work.
     *
     * @return true if this instance ran the task
     */
    public boolean runExclusively(String name, Runnable task) {
        long key = lockKey(name);
        try {
            return Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection -> {
                if (!tryLock(connection, key)) {
                    return false;
                }
                try {
                    task.run();
                } finally {
                    unlock(connection, key, name);
                }
                return true;
            }));
        } catch (RuntimeException exception) {
            // The lock could not be taken at all - an unreachable database,
            // most likely. Reported as "did not run", which is true, rather
            // than thrown into the scheduler.
            log.error("Could not take the '{}' job lock; skipping this run", name, exception);
            return false;
        }
    }

    private boolean tryLock(Connection connection, long key) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
            statement.setLong(1, key);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private void unlock(Connection connection, long key, String name) {
        try (PreparedStatement statement = connection.prepareStatement("SELECT pg_advisory_unlock(?)")) {
            statement.setLong(1, key);
            statement.executeQuery().close();
        } catch (SQLException exception) {
            log.warn("Could not release the '{}' job lock; it clears when the connection closes",
                    name, exception);
        }
    }

    /**
     * A stable 64-bit key for a lock name.
     *
     * Advisory locks are numbers, and the number must be identical in every JVM
     * that ever runs this code. {@code String.hashCode()} is stable and
     * specified but is 32 bits and collides readily; the first eight bytes of a
     * SHA-256 do not, and cost nothing at once-a-day.
     */
    private long lockKey(String name) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(name.getBytes(StandardCharsets.UTF_8));
            long key = 0;
            for (int i = 0; i < 8; i++) {
                key = (key << 8) | (digest[i] & 0xffL);
            }
            return key;
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by every JVM", impossible);
        }
    }
}
