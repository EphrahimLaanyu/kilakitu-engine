-- KilaKitu: one-off schema correction, to run against the production database
-- BEFORE (or immediately after) deploying the engine build that changes
-- Product.classification from @OneToOne to @ManyToOne.
--
-- Why this cannot be left to Hibernate:
--   ddl-auto: update adds things. It never drops them. The unique constraint
--   below was created by the old @OneToOne mapping and will survive the
--   deployment, so a second product taking the same classification would keep
--   failing with a duplicate-key error even though the code is corrected.
--
-- Safe to run more than once. Takes a brief ACCESS EXCLUSIVE lock on
-- tbl_product; run it during a quiet moment.

BEGIN;

-- Show what is there first (the name is generated, so match on the definition).
SELECT conname, pg_get_constraintdef(oid) AS definition
FROM   pg_constraint
WHERE  conrelid = 'tbl_product'::regclass
AND    contype  = 'u';

DO $$
DECLARE
    constraint_name text;
BEGIN
    SELECT conname INTO constraint_name
    FROM   pg_constraint
    WHERE  conrelid = 'tbl_product'::regclass
    AND    contype  = 'u'
    AND    pg_get_constraintdef(oid) = 'UNIQUE (classificationfk)';

    IF constraint_name IS NULL THEN
        RAISE NOTICE 'No unique constraint on classificationfk. Nothing to do.';
    ELSE
        EXECUTE format('ALTER TABLE tbl_product DROP CONSTRAINT %I', constraint_name);
        RAISE NOTICE 'Dropped %', constraint_name;
    END IF;
END $$;

-- A plain index in its place: the foreign key is still worth looking up
-- quickly, it just must not be unique.
CREATE INDEX IF NOT EXISTS idx_product_classificationfk
    ON tbl_product (classificationfk);

COMMIT;
