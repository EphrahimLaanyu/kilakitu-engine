-- V17: split tbl_user.name into firstname and lastname.
--
-- The single "name" field stayed. Everywhere that already reads it - reviews,
-- retailer rows, the order customer-name fallback, and five raw SQL queries
-- behind the admin dashboard's customer lists - keeps working unchanged,
-- because the application layer now always derives
-- name = (firstname + " " + lastname).trim() and keeps all three columns in
-- sync on every create and edit. Only registration and the admin's edit form
-- actually collect two fields now.
--
-- Additive and nullable: no rewrite, no existing row touched beyond the
-- backfill below, which is best-effort and never fails. A name with no space
-- (one word, or a company-style single token) becomes firstname only, with
-- lastname left null rather than guessed at.

ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS firstname character varying(100);
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS lastname  character varying(100);

UPDATE public.tbl_user
SET firstname = CASE
                   WHEN position(' ' in btrim(name)) > 0
                     THEN split_part(btrim(name), ' ', 1)
                   ELSE nullif(btrim(name), '')
                 END,
    lastname  = CASE
                   WHEN position(' ' in btrim(name)) > 0
                     THEN nullif(btrim(substring(btrim(name) from position(' ' in btrim(name)) + 1)), '')
                   ELSE NULL
                 END
WHERE name IS NOT NULL
  AND btrim(name) <> ''
  AND firstname IS NULL;
