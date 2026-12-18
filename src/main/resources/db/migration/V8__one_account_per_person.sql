-- V8: one account per email, one per phone - enforced by the database.
--
-- THE PROBLEM
-- AuthenticationService.register asks "does this email exist?", gets no, and
-- then inserts. Two sign-ups arriving together both pass that check and both
-- insert, because nothing in the database says they cannot. Proved against a
-- copy of the live data: two concurrent inserts, two accounts, same email.
--
-- WHY IT MATTERS MORE THAN IT LOOKS
-- UserRepository declares:
--     User findByPhone(String phone);
-- A single User, not a list. The moment two rows share a phone number, Spring
-- Data throws instead of returning one - so sign-in, registration's own
-- duplicate check, and PASSWORD RECOVERY all fail for that person. The customer
-- who most needs to get back into their account is the one who cannot. Their
-- orders also split across the two accounts, so each sign-in shows half a
-- history.
--
-- A check in Java cannot fix this. Only one thing can be in two places at once
-- and still be correct, and it is not application code.

DO $$
DECLARE
    dup_emails bigint;
    dup_phones bigint;
BEGIN
    SELECT count(*) INTO dup_emails FROM (
        SELECT lower(email) FROM tbl_user
        WHERE email IS NOT NULL AND btrim(email) <> ''
        GROUP BY 1 HAVING count(*) > 1) d;

    SELECT count(*) INTO dup_phones FROM (
        SELECT phone FROM tbl_user
        WHERE phone IS NOT NULL AND btrim(phone) <> ''
        GROUP BY 1 HAVING count(*) > 1) d;

    IF dup_emails > 0 OR dup_phones > 0 THEN
        -- Stop rather than guess. Merging two accounts means deciding which
        -- orders, which address and which password survive, and that is a
        -- decision for a person who knows the customer, not for a migration.
        RAISE EXCEPTION
            'Cannot enforce one account per person: % duplicated email(s) and % duplicated phone(s) already exist. '
            'Merge them by hand first - the orders of both accounts must be moved onto the one that is kept.',
            dup_emails, dup_phones;
    END IF;
END $$;

-- Case-insensitive, because register() lower-cases the address before storing
-- it but nothing stopped an older row from holding Amina@Example.com. Partial,
-- because guest checkout creates accounts with no email at all and many of
-- them may coexist.
CREATE UNIQUE INDEX IF NOT EXISTS ux_user_email_lower
    ON tbl_user (lower(email))
    WHERE email IS NOT NULL AND btrim(email) <> '';

-- The phone number is the real identity here: guest checkout keys on it, and
-- password recovery looks a person up by it.
CREATE UNIQUE INDEX IF NOT EXISTS ux_user_phone
    ON tbl_user (phone)
    WHERE phone IS NOT NULL AND btrim(phone) <> '';

-- THE OTP CONSTRAINT GOES - but not for the reason it first appeared.
--
-- tbl_user_otp_key makes every verification code unique across every account.
-- The live table still holds 121 plaintext five-character codes, none cleared,
-- and against THAT data the constraint genuinely refuses legitimate sign-ups:
-- inserting a user whose code matched an existing one was rejected outright
-- when tested on a copy.
--
-- The new engine does not store codes that way. Every write is
--     passwordEncoder.encode(otp)
-- and codes are cleared on verification, so each stored value is a bcrypt hash
-- with its own random salt and two can never collide. The constraint is
-- therefore harmless in the code being deployed.
--
-- It is dropped anyway, for two smaller reasons. It maintains a unique index
-- over 60-character hashes that nothing queries - the only lookup is
-- findByEmailAndOtp, already scoped to one person. And it is a trap: the day
-- someone stores a plain code again, sign-ups start failing at random with a
-- database error nobody will connect to this constraint.

ALTER TABLE tbl_user DROP CONSTRAINT IF EXISTS tbl_user_otp_key;
