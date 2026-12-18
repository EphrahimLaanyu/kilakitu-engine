-- Ties a refresh token to the session it belongs to, so signing out on one
-- device ends that device's session and no other.
--
-- THE PROBLEM THIS FIXES
--
-- A sign-in issued two tokens: an access token, written to tbl_token, and a
-- refresh token that was never stored anywhere. Signing out revoked the access
-- token row. The refresh token was untouched, because there was nothing to
-- touch - so it went on minting fresh access tokens for its whole seven-day
-- life, past the sign-out, and past the revoke-everything that a password
-- reset performs.
--
-- On a shared computer - the case sign-out exists for - the next person could
-- keep the session alive indefinitely.
--
-- WHAT THIS ADDS
--
-- One column. Both tokens from a sign-in are stored with the same sessionid,
-- so revoking "the session" means revoking every row that shares it, and the
-- refresh token dies with the access token it came with.
--
-- Deliberately NOT NULL-free: it stays nullable because tbl_token is written
-- on a live sign-in path, and a NOT NULL column plus any writer that forgets
-- it is a failed login rather than a caught mistake. The code treats a null
-- sessionid as "this row is its own session", which is exactly what the
-- backfill below makes true for every row written before today.

ALTER TABLE tbl_token ADD COLUMN IF NOT EXISTS sessionid varchar(64);

COMMENT ON COLUMN tbl_token.sessionid IS
  'Groups the access and refresh tokens issued by one sign-in. Revoking a session revokes every row sharing this value.';

-- Existing rows are access tokens with no stored refresh token, so each one is
-- a session of its own. gen_random_uuid() is available without an extension on
-- PostgreSQL 13+. The live server runs 15.
UPDATE tbl_token
   SET sessionid = replace(gen_random_uuid()::text, '-', '')
 WHERE sessionid IS NULL;

-- Revoking a session looks rows up by this, on every sign-out.
CREATE INDEX IF NOT EXISTS idx_token_sessionid ON tbl_token (sessionid);

-- The check constraint Hibernate generated pins tokentype to 'BEARER' alone.
-- A refresh token row cannot be written until it also admits 'REFRESH', and
-- without this the first sign-in after deploy fails on a constraint violation
-- rather than anything that names the cause.
--
-- The constraint name is Hibernate's, so it is dropped by name if present and
-- by lookup if it was ever generated under a different one.
DO $$
DECLARE
    constraint_name text;
BEGIN
    FOR constraint_name IN
        SELECT con.conname
          FROM pg_constraint con
          JOIN pg_class rel ON rel.oid = con.conrelid
         WHERE rel.relname = 'tbl_token'
           AND con.contype = 'c'
           AND pg_get_constraintdef(con.oid) LIKE '%tokentype%'
    LOOP
        EXECUTE format('ALTER TABLE tbl_token DROP CONSTRAINT %I', constraint_name);
        RAISE NOTICE 'V11: dropped the old tokentype check constraint (%)', constraint_name;
    END LOOP;
END $$;

ALTER TABLE tbl_token
  ADD CONSTRAINT tbl_token_tokentype_check
  CHECK (tokentype IS NULL OR tokentype IN ('BEARER', 'REFRESH'));

DO $$
DECLARE
    without_session bigint;
BEGIN
    SELECT count(*) INTO without_session FROM tbl_token WHERE sessionid IS NULL;
    IF without_session = 0 THEN
        RAISE NOTICE 'V11: every token row now belongs to a session, and REFRESH tokens may be stored.';
    ELSE
        RAISE WARNING 'V11: % token row(s) still have no sessionid. Signing out will revoke those rows individually rather than by session.', without_session;
    END IF;
END $$;
