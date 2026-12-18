-- V19: backfill tbl_product.condition into the fixed badge vocabulary
-- (New / Refurbished / Used / For Parts).
--
-- Condition has always been a free-text column, so the catalogue has years
-- of hand-typed values ("Brand new", "like new", "second hand", "fairly
-- used", "for spares", blank, etc). The admin form's dropdown and the engine
-- (ProductServiceImpl#normalizeCondition) now only ever write one of the four
-- fixed values going forward; this migration does the one-time pass over
-- everything already in the table, so every product card can show a short,
-- trustworthy badge instead of falling back to raw text.
--
-- The CASE below mirrors normalizeCondition()'s priority order exactly, so a
-- row backfilled here and a row saved fresh through the app land on the same
-- value for the same input:
--   1. Already an exact (case-insensitive) match -> left as the canonical form.
--   2. Mentions "part" or "spare"                -> For Parts.
--   3. Mentions "refurb"                          -> Refurbished.
--   4. Mentions "used" / "second" / "pre-owned"   -> Used.
--   5. Mentions "new"                             -> New.
--   6. Anything else, including blank/NULL        -> Used (never an overclaim
--      for a listing nobody graded).
--
-- No new column, no constraint: condition stays the free nvarchar(255) it
-- already was, so a future admin SQL fix-up is never blocked by this.

UPDATE public.tbl_product
SET condition = CASE
    WHEN condition IS NOT NULL AND lower(trim(condition)) = 'new' THEN 'New'
    WHEN condition IS NOT NULL AND lower(trim(condition)) = 'refurbished' THEN 'Refurbished'
    WHEN condition IS NOT NULL AND lower(trim(condition)) = 'used' THEN 'Used'
    WHEN condition IS NOT NULL AND lower(trim(condition)) = 'for parts' THEN 'For Parts'
    WHEN condition IS NOT NULL AND (
            lower(condition) LIKE '%part%'
            OR lower(condition) LIKE '%spare%'
        ) THEN 'For Parts'
    WHEN condition IS NOT NULL AND lower(condition) LIKE '%refurb%' THEN 'Refurbished'
    WHEN condition IS NOT NULL AND (
            lower(condition) LIKE '%used%'
            OR lower(condition) LIKE '%second%'
            OR lower(condition) LIKE '%pre-owned%'
            OR lower(condition) LIKE '%preowned%'
            OR lower(condition) LIKE '%pre owned%'
        ) THEN 'Used'
    WHEN condition IS NOT NULL AND lower(condition) LIKE '%new%' THEN 'New'
    ELSE 'Used'
END
WHERE condition IS DISTINCT FROM (CASE
    WHEN condition IS NOT NULL AND lower(trim(condition)) = 'new' THEN 'New'
    WHEN condition IS NOT NULL AND lower(trim(condition)) = 'refurbished' THEN 'Refurbished'
    WHEN condition IS NOT NULL AND lower(trim(condition)) = 'used' THEN 'Used'
    WHEN condition IS NOT NULL AND lower(trim(condition)) = 'for parts' THEN 'For Parts'
    WHEN condition IS NOT NULL AND (
            lower(condition) LIKE '%part%'
            OR lower(condition) LIKE '%spare%'
        ) THEN 'For Parts'
    WHEN condition IS NOT NULL AND lower(condition) LIKE '%refurb%' THEN 'Refurbished'
    WHEN condition IS NOT NULL AND (
            lower(condition) LIKE '%used%'
            OR lower(condition) LIKE '%second%'
            OR lower(condition) LIKE '%pre-owned%'
            OR lower(condition) LIKE '%preowned%'
            OR lower(condition) LIKE '%pre owned%'
        ) THEN 'Used'
    WHEN condition IS NOT NULL AND lower(condition) LIKE '%new%' THEN 'New'
    ELSE 'Used'
END);
