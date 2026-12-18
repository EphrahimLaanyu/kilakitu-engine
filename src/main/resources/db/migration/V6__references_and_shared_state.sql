-- V6: order references that cannot repeat, and somewhere to count sign-in
-- attempts that is not one JVM's memory.
--
-- ORDER REFERENCES
-- Both are Common.randomAlphaNumeric(n) called once, with nothing checking the
-- result and no constraint behind it. Five characters is 60 million
-- combinations, which sounds ample - but the question is not "will the next one
-- clash with a particular order", it is "will ANY TWO of them ever clash", and
-- that arrives far sooner:
--
--     1,000 orders     0.8%
--    10,000 orders    56%
--    50,000 orders    effectively certain
--
-- Two different failures follow, and the second is the expensive one.
--
-- A repeated ORDER NUMBER breaks tracking. findFirstByOrderid... takes the
-- first match, so a customer entering their own number gets somebody else's
-- order, fails the phone check, and is told their own valid order does not
-- exist. Not a leak - the phone check holds - just a customer who cannot see
-- their delivery and no way to explain why.
--
-- A repeated PAYBILL REFERENCE is worse. findByPaybillref returns a single
-- order, so two matches throw, inside the handler for a payment that has
-- already left the customer's phone.
--
-- These indexes make the database the referee. OrderReferences retries on a
-- clash before it ever gets here; this is what catches two instances
-- generating the same value in the same instant.

-- FIRST, THOUGH: THESE RUN AGAINST A DATABASE THAT ALREADY HAS ORDERS IN IT.
-- If two existing orders already share a reference, CREATE UNIQUE INDEX fails,
-- the migration fails, and the engine does not start. Finding that out during a
-- deploy is the worst possible time, so the duplicates are repaired here first
-- rather than warned about.
--
-- Which one gets rewritten matters. The OLDEST order keeps its reference,
-- because that is the one a customer has most likely already been given, quoted
-- on the phone, or typed into tracking. The newer collision is reissued.
-- Nothing is deleted, and every change is recorded in tbl_reference_repair so
-- there is an audit trail rather than a mystery.

CREATE TABLE IF NOT EXISTS public.tbl_reference_repair (
    id serial PRIMARY KEY,
    orderfk integer NOT NULL,
    field character varying(20) NOT NULL,
    oldvalue character varying(255),
    newvalue character varying(255),
    repairedat timestamp(6) without time zone DEFAULT now()
);

-- Order numbers. Keeps the lowest id per colliding reference, reissues the rest
-- as 8 characters, and loops until nothing collides (a reissue could itself
-- collide, however unlikely).
DO $$
DECLARE
    fixed integer;
    guard integer := 0;
BEGIN
    LOOP
        WITH dupes AS (
            SELECT id, orderid,
                   row_number() OVER (PARTITION BY lower(orderid) ORDER BY id) AS rn
            FROM tbl_order
            WHERE orderid IS NOT NULL
        ), reissue AS (
            UPDATE tbl_order o
            SET orderid = upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 8))
            FROM dupes d
            WHERE o.id = d.id AND d.rn > 1
            RETURNING o.id, d.orderid AS oldvalue, o.orderid AS newvalue
        )
        INSERT INTO tbl_reference_repair (orderfk, field, oldvalue, newvalue)
        SELECT id, 'orderid', oldvalue, newvalue FROM reissue;

        GET DIAGNOSTICS fixed = ROW_COUNT;
        guard := guard + 1;
        EXIT WHEN fixed = 0 OR guard > 10;
    END LOOP;
END $$;

-- Paybill references, same treatment. 'Nil' is the pay-on-delivery placeholder
-- and is left alone.
DO $$
DECLARE
    fixed integer;
    guard integer := 0;
BEGIN
    LOOP
        WITH dupes AS (
            SELECT id, paybillref,
                   row_number() OVER (PARTITION BY paybillref ORDER BY id) AS rn
            FROM tbl_order
            WHERE paybillref IS NOT NULL AND paybillref <> 'Nil'
        ), reissue AS (
            UPDATE tbl_order o
            SET paybillref = upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 6))
            FROM dupes d
            WHERE o.id = d.id AND d.rn > 1
            RETURNING o.id, d.paybillref AS oldvalue, o.paybillref AS newvalue
        )
        INSERT INTO tbl_reference_repair (orderfk, field, oldvalue, newvalue)
        SELECT id, 'paybillref', oldvalue, newvalue FROM reissue;

        GET DIAGNOSTICS fixed = ROW_COUNT;
        guard := guard + 1;
        EXIT WHEN fixed = 0 OR guard > 10;
    END LOOP;
END $$;

-- After a deploy, this should be empty. If it is not, those customers' order
-- numbers changed and the old value is recorded next to the new one:
--     select * from tbl_reference_repair;

-- The tracking lookup ignores case, so the constraint has to as well: a unique
-- index on the raw column would allow 'A1B2C' beside 'a1b2c', which the lookup
-- cannot tell apart. Partial, because orders may legitimately have no reference.
CREATE UNIQUE INDEX IF NOT EXISTS ux_order_orderid_lower
    ON public.tbl_order (lower(orderid))
    WHERE orderid IS NOT NULL;

-- 'Nil' is the placeholder written on pay-on-delivery orders, which never take
-- a paybill payment. Excluded rather than made unique.
CREATE UNIQUE INDEX IF NOT EXISTS ux_order_paybillref
    ON public.tbl_order (paybillref)
    WHERE paybillref IS NOT NULL AND paybillref <> 'Nil';


-- SIGN-IN ATTEMPTS
-- AttemptLimiter counts failures in a ConcurrentHashMap inside one JVM. Two
-- engines each keep their own count, so six attempts becomes twelve, and the
-- lockout an attacker meets on one instance is simply not there on the other -
-- which a load balancer arranges for them automatically.
--
-- The key is a SHA-256 of the email or phone, never the address itself: this
-- table fills with whatever an attacker types into the sign-in box, mostly
-- other people's addresses, and none of that should sit here readable. Hashing
-- also fixes the length, so a very long key cannot overflow the column.
--
-- Deliberately not a JPA entity. Hibernate runs in validate mode, and a table
-- it does not know about is a table it cannot disagree with.
CREATE TABLE IF NOT EXISTS public.tbl_login_attempt (
    attemptkey  character varying(64) NOT NULL,
    failures    integer NOT NULL DEFAULT 0,
    lockeduntil timestamp(6) without time zone,
    lastseen    timestamp(6) without time zone NOT NULL,
    CONSTRAINT tbl_login_attempt_pkey PRIMARY KEY (attemptkey)
);

-- The hourly purge deletes by age.
CREATE INDEX IF NOT EXISTS ix_login_attempt_lastseen ON public.tbl_login_attempt (lastseen);
