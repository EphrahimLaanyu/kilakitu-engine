-- Corrects the bad catalogue data found in the live database (27 Sep 2026,
-- re-checked against the live catalogue on 12 Nov 2026: the same 28 rows).
--
-- HOW TO RUN IT: `bash scripts/07-product-data-fix.sh` in KilaKitu Ops does
-- all of this, including the undo file. By hand, on the server:
--   Look:     sudo -u postgres psql -X -d kilakitu < preview-product-fix.sql
--   Undo file:sudo -u postgres psql -X -d kilakitu -At < backup-product-fix.sql > product-fix-undo.sql
--   Dry run:  sudo -u postgres psql -X -d kilakitu -v ON_ERROR_STOP=1 < fix-product-data.sql
--   Apply:    sudo -u postgres psql -X -d kilakitu -v ON_ERROR_STOP=1 -v apply=1 < fix-product-data.sql
--   Undo:     sudo -u postgres psql -X -d kilakitu -v ON_ERROR_STOP=1 < product-fix-undo.sql
-- One transaction; nothing is deleted. Safe on the old engine and the new one;
-- no restart needed (products are not cached). Running it twice changes nothing
-- the second time. If any check fails at the end, NOTHING is kept.
--
-- The "bad row" rule below is repeated in preview-product-fix.sql and
-- backup-product-fix.sql. Change all three together.
--
-- LEFT ALONE ON PURPOSE: the seven test products (61, 64, 65, 69, 70, 71, 72)
-- are already hidden (status 0), and deleting them would break any order that
-- references one. Only their ratings are clamped.

BEGIN;
-- Held for well under a second: no order or admin edit can change a product
-- between the check below and the updates.
LOCK TABLE tbl_product IN SHARE ROW EXCLUSIVE MODE;

-- 0. When the wrapper passes -v sum=... (the fingerprint of the bad rows when
-- the undo file was saved): stop if any of them has changed since, or a new
-- one has appeared, so every change made here has an exact line in the undo file.
\if :{?sum}
SELECT md5(coalesce(string_agg(format('%s,%s,%s,%s,%s,%s', id, rating, quantity, cost, discount, status), ';' ORDER BY id), '')) = :'sum' AS covered
  FROM tbl_product
 WHERE (rating > 5 OR rating < 0 OR quantity < 0 OR discount < 0
        OR (cost > 0 AND discount >= cost) OR (cost <= 0 AND status = 1)
        OR (id = 371 AND cost <= 0 AND name = 'Computer repair and maintenance')) \gset
\if :covered
\else
DO $$BEGIN RAISE EXCEPTION 'A product changed after the undo file was saved. Nothing was changed - run the script again.'; END$$;
\endif
\endif

-- 1. RATINGS OUTSIDE 0-5 (26 products above 5). The old storefront draws one
-- star per point, so 6-8 drew a broken row (product 61 holds 54). Clamped.
UPDATE tbl_product SET rating = 5 WHERE rating > 5;
UPDATE tbl_product SET rating = 0 WHERE rating < 0;

-- 2. NEGATIVE STOCK (product 14, Dell Latitude 5420, -2). Two more were sold
-- than existed. 0 is the honest value; the two orders still need filling.
UPDATE tbl_product SET quantity = 0 WHERE quantity < 0;

-- 3. PRODUCT 130 (EX-Dell Latitude 3350 i5 touchscreen): cost 35,100 with a
-- discount of -17,100 - the minus sign was a typo. Jeff, 12 Nov 2026: it sells
-- at KES 18,000, i.e. "was 35,100, now 18,000". Only if it still holds the
-- bad values, so a price set in the admin meanwhile is never overwritten.
UPDATE tbl_product SET discount = 17100
 WHERE id = 130 AND cost = 35100 AND discount = -17100;

-- 4. PRODUCT 371 "Computer repair and maintenance": price 0, so the shop
-- offered it free. Jeff, 12 Nov 2026: give it a price. KES 2,000 - where
-- Nairobi shops' published ranges for maintenance meet (KES 1,000-2,500 and
-- 2,000-4,000). Discount cleared with it, so it sells at exactly 2,000.
-- Its stock is 0: it shows as out of stock until staff set a quantity.
-- Only if it is still unpriced.
UPDATE tbl_product SET cost = 2000, discount = 0
 WHERE id = 371 AND cost <= 0 AND name = 'Computer repair and maintenance';

-- 5. ANY OTHER NEGATIVE DISCOUNT. None today; a discount can only lower a price.
UPDATE tbl_product SET discount = 0 WHERE discount < 0;

-- 6. A DISCOUNT AT OR ABOVE THE PRICE makes the item free. None today. The
-- engine refuses saving one (discount must be below the price); this matches.
UPDATE tbl_product SET discount = 0 WHERE cost > 0 AND discount >= cost;

-- 7. ANYTHING ELSE VISIBLE WITH NO PRICE is hidden until someone prices it.
UPDATE tbl_product SET status = 0 WHERE cost <= 0 AND status = 1;

-- Checks.
SELECT 'ratings outside 0-5 remaining'  AS check, count(*)::text AS result FROM tbl_product WHERE rating > 5 OR rating < 0
UNION ALL SELECT 'negative stock remaining',         count(*)::text FROM tbl_product WHERE quantity < 0
UNION ALL SELECT 'negative discounts remaining',     count(*)::text FROM tbl_product WHERE discount < 0
UNION ALL SELECT 'discount at/over price remaining', count(*)::text FROM tbl_product WHERE cost > 0 AND discount >= cost
UNION ALL SELECT 'free and visible remaining',       count(*)::text FROM tbl_product WHERE cost <= 0 AND status = 1
UNION ALL SELECT 'product 130 sells at',             coalesce((SELECT (cost - discount)::text FROM tbl_product WHERE id = 130), 'missing')
UNION ALL SELECT 'product 371 sells at',             coalesce((SELECT (cost - discount)::text || CASE WHEN status = 1 THEN ', visible' ELSE ', hidden' END FROM tbl_product WHERE id = 371), 'missing');

-- The checks are enforced, not just printed: any bad row left means nothing
-- is kept (ON_ERROR_STOP stops here and the transaction is rolled back).
DO $$BEGIN
  IF EXISTS (SELECT 1 FROM tbl_product
              WHERE rating > 5 OR rating < 0 OR quantity < 0 OR discount < 0
                 OR (cost > 0 AND discount >= cost) OR (cost <= 0 AND status = 1)) THEN
    RAISE EXCEPTION 'Checks failed: a bad product row is left. Nothing was changed.';
  END IF;
END$$;

-- Kept only when run with -v apply=1 (apply=0 or apply=no is a dry run).
\if :{?apply}
\if :apply
COMMIT;
\echo 'APPLIED: changes committed.'
\else
ROLLBACK;
\echo 'DRY RUN: everything rolled back. Re-run with -v apply=1 to keep it.'
\endif
\else
ROLLBACK;
\echo 'DRY RUN: everything rolled back. Re-run with -v apply=1 to keep it.'
\endif
