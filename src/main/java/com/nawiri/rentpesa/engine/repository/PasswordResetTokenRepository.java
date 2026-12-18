package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.PasswordResetToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.sql.Timestamp;
import java.util.Optional;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {

    @Query("""
        select t from PasswordResetToken t
        join fetch t.user
        where t.tokenHash = :tokenHash
        """)
    Optional<PasswordResetToken> findWithUserByTokenHash(@Param("tokenHash") String tokenHash);

    /**
     * Atomically marks a single-use token as consumed only if it is unused and unexpired.
     * Returns 1 when claimed by this call, or 0 if already used, expired, or missing.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update PasswordResetToken t
        set t.usedAt = :now
        where t.tokenHash = :tokenHash
          and t.usedAt is null
          and t.expiresAt > :now
        """)
    int consumeIfValid(@Param("tokenHash") String tokenHash, @Param("now") Timestamp now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PasswordResetToken t where t.user.id = :userId and t.usedAt is null")
    int deleteUnusedByUserId(@Param("userId") Integer userId);
}
