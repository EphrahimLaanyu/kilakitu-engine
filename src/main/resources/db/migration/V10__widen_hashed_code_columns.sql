-- One-time codes are no longer stored as the six digits the customer is sent.
-- They are bcrypt-hashed, the same way a password is, so that someone who can
-- read the database still cannot sign in as a customer. A bcrypt hash is 60
-- characters.
--
-- On a database created from V1 these columns are already varchar(255) and
-- this migration does nothing. On the live database they are the original,
-- much narrower columns from before the codes were hashed:
--
--     tbl_user.otp                 varchar(20)
--     tbl_user.otpforgotpassword   varchar(50)
--
-- Writing a 60-character hash into either one fails with
-- "value too long for type character varying", which Postgres raises as an
-- error, not a truncation. The effect on the live server would be that
-- SIGNUP and PASSWORD RESET both return 500 and no customer can create an
-- account or recover one.
--
-- This was not caught by Hibernate's schema validation: validate checks that
-- a column exists and that its type matches, and does NOT compare lengths.
-- It was not caught by testing either, because every test database is built
-- from V1, where the columns are already wide enough. It only appears on a
-- database that predates the hashing change - which is to say, on the one
-- that matters.
--
-- Widening a varchar is a metadata-only change in Postgres: no table rewrite,
-- no lock held while rows are copied, and no existing value is altered.

DO $$
DECLARE
    current_len integer;
BEGIN
    SELECT character_maximum_length INTO current_len
    FROM information_schema.columns
    WHERE table_schema = 'public' AND table_name = 'tbl_user' AND column_name = 'otp';

    IF current_len IS NOT NULL AND current_len < 255 THEN
        ALTER TABLE tbl_user ALTER COLUMN otp TYPE varchar(255);
        RAISE NOTICE 'tbl_user.otp widened from varchar(%) to varchar(255)', current_len;
    END IF;

    SELECT character_maximum_length INTO current_len
    FROM information_schema.columns
    WHERE table_schema = 'public' AND table_name = 'tbl_user' AND column_name = 'otpforgotpassword';

    IF current_len IS NOT NULL AND current_len < 255 THEN
        ALTER TABLE tbl_user ALTER COLUMN otpforgotpassword TYPE varchar(255);
        RAISE NOTICE 'tbl_user.otpforgotpassword widened from varchar(%) to varchar(255)', current_len;
    END IF;

    SELECT character_maximum_length INTO current_len
    FROM information_schema.columns
    WHERE table_schema = 'public' AND table_name = 'tbl_user' AND column_name = 'logincode';

    IF current_len IS NOT NULL AND current_len < 255 THEN
        ALTER TABLE tbl_user ALTER COLUMN logincode TYPE varchar(255);
        RAISE NOTICE 'tbl_user.logincode widened from varchar(%) to varchar(255)', current_len;
    END IF;
END $$;

-- The same column is also NOT NULL on the live database, left over from when
-- every account carried a code forever. The code is now cleared the moment it
-- has been used, so that a code cannot be replayed:
--
--     user.setOtp(null);
--
-- Against a NOT NULL column that update is rejected, and the whole
-- verification transaction rolls back. The customer types the right code and
-- is told it conflicts with something already saved; their account stays
-- unverified. Signing up would appear to work and verifying would never
-- succeed.
--
-- Dropping NOT NULL cannot fail and cannot lose data: every existing row
-- keeps whatever value it has.

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'tbl_user'
          AND column_name = 'otp' AND is_nullable = 'NO'
    ) THEN
        ALTER TABLE tbl_user ALTER COLUMN otp DROP NOT NULL;
        RAISE NOTICE 'tbl_user.otp is now nullable, so a used code can be cleared';
    END IF;
END $$;
