package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.Token;
import com.nawiri.rentpesa.engine.entity.TokenType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TokenRepository extends JpaRepository<Token, Integer> {

    /**
     * Every live token on an account, access and refresh alike.
     *
     * The condition used to read {@code (t.expired = false or t.revoked = false)}.
     * That OR meant a token with only ONE of the two flags set came back as
     * valid: revoked-but-not-expired counted as live. It happened to be
     * harmless, because every writer in this codebase sets both flags
     * together - but it is a trap for the next one that sets only `revoked`,
     * and the refresh path now depends on this answer being right.
     */
    @Query("""
      select t from Token t
      where t.user.id = :id and t.expired = false and t.revoked = false
      """)
    List<Token> findAllValidTokenByUser(Integer id);

    Optional<Token> findByToken(String token);

    /**
     * Both tokens from one sign-in. Signing out revokes these together, so a
     * refresh token cannot outlive the session it was issued with.
     */
    List<Token> findAllBySessionid(String sessionid);

    /**
     * Live sessions on an account, newest first.
     *
     * Sessions, not rows: a sign-in now writes two rows, so counting rows
     * would have halved how many devices a customer may stay signed in on.
     */
    @Query("""
      select t.sessionid from Token t
      where t.user.id = :id and t.expired = false and t.revoked = false
        and t.sessionid is not null
      group by t.sessionid
      order by max(t.id) desc
      """)
    List<String> findLiveSessionIdsNewestFirst(@Param("id") Integer id);

    /**
     * One account's live token of a given kind. Used to retire the old access
     * token when a refresh issues a new one for the same session.
     */
    @Query("""
      select t from Token t
      where t.sessionid = :sessionid and t.tokentype = :type
        and t.expired = false and t.revoked = false
      """)
    List<Token> findLiveBySessionAndType(@Param("sessionid") String sessionid,
                                        @Param("type") TokenType type);

    /**
     * Locks one session until the surrounding transaction ends.
     *
     * Signing out and refreshing both take this lock first, so they cannot
     * interleave. Without it a refresh could check "session still live", a
     * sign-out could revoke the rows it could see, and the refresh could then
     * save a new access token the sign-out never saw - alive for a day after
     * the person signed out.
     *
     * It locks the session's REFRESH row only - one row per session. Locking
     * every row of the session deadlocked under simultaneous sign-outs (two
     * tabs, a double click): each request locked the rows in a different
     * order and PostgreSQL killed one with a 500. A single row cannot be
     * locked in two orders.
     */
    @Query(value = "select id from tbl_token where sessionid = :sessionid and tokentype = 'REFRESH' order by id for update",
           nativeQuery = true)
    List<Integer> lockSession(@Param("sessionid") String sessionid);

    /**
     * Locks every REFRESH token row belonging to one account in deterministic id order
     * so an in-flight refresh cannot mint a new access token while a password change,
     * password reset, or account removal is revoking all sessions.
     */
    @Query(value = "select id from tbl_token where user_id = :userId and tokentype = 'REFRESH' order by id for update",
           nativeQuery = true)
    List<Integer> lockAllUserRefreshTokens(@Param("userId") Integer userId);

    /**
     * Atomically marks every non-revoked or non-expired token (access and refresh) for
     * the account as both expired and revoked. Call after {@link #lockAllUserRefreshTokens}.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
      update Token t set t.expired = true, t.revoked = true
      where t.user.id = :userId and (t.expired = false or t.revoked = false)
      """)
    int revokeAllByUserId(@Param("userId") Integer userId);

    /** Ends a whole session in one statement. Call after {@link #lockSession}. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Token t set t.expired = true, t.revoked = true where t.sessionid = :sessionid")
    int revokeSession(@Param("sessionid") String sessionid);

    /** Ends the live tokens of one kind in a session. Call after {@link #lockSession}. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
      update Token t set t.expired = true, t.revoked = true
      where t.sessionid = :sessionid and t.tokentype = :type
        and t.expired = false and t.revoked = false
      """)
    int revokeLiveInSession(@Param("sessionid") String sessionid, @Param("type") TokenType type);

    /**
     * Whether one row is still live, read straight from the database rather
     * than from an entity loaded earlier in the request, which may be stale.
     */
    @Query(value = "select count(*) from tbl_token where id = :id and revoked = false and expired = false",
           nativeQuery = true)
    long countLiveById(@Param("id") Integer id);
}
