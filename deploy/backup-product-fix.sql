-- Read-only. Prints the undo file for fix-product-data.sql: SQL that puts back
-- ONLY the values the fix changes, and only where they still hold the value
-- the fix left. So undoing later never reverses a sale, a restock or an admin
-- edit made since. Same "bad row" rule as the fix and the preview.
--   sudo -u postgres psql -X -d kilakitu -At < backup-product-fix.sql > product-fix-undo.sql
SELECT '-- Undo for fix-product-data.sql, saved ' || to_char(now(), 'YYYY-MM-DD HH24:MI:SS TZ');
SELECT '-- ids: ' || coalesce(string_agg(id::text, ',' ORDER BY id), '')
  FROM tbl_product
 WHERE rating > 5 OR rating < 0 OR quantity < 0 OR discount < 0
    OR (cost > 0 AND discount >= cost) OR (cost <= 0 AND status = 1)
    OR (id = 371 AND cost <= 0 AND name = 'Computer repair and maintenance');
SELECT '-- sum: ' || md5(coalesce(string_agg(format('%s,%s,%s,%s,%s,%s', id, rating, quantity, cost, discount, status), ';' ORDER BY id), ''))
  FROM tbl_product
 WHERE rating > 5 OR rating < 0 OR quantity < 0 OR discount < 0
    OR (cost > 0 AND discount >= cost) OR (cost <= 0 AND status = 1)
    OR (id = 371 AND cost <= 0 AND name = 'Computer repair and maintenance');
\echo BEGIN;
SELECT stmt FROM (
  SELECT id, 1 AS n, format('UPDATE tbl_product SET rating = %s WHERE id = %s AND rating = %s;',
                            rating, id, CASE WHEN rating > 5 THEN 5 ELSE 0 END) AS stmt
    FROM tbl_product WHERE rating > 5 OR rating < 0
  UNION ALL
  SELECT id, 2, format('UPDATE tbl_product SET quantity = %s WHERE id = %s AND quantity = 0;', quantity, id)
    FROM tbl_product WHERE quantity < 0
  UNION ALL
  SELECT id, 3, CASE
           WHEN id = 130 AND cost = 35100 AND discount = -17100 THEN
             'UPDATE tbl_product SET discount = -17100 WHERE id = 130 AND cost = 35100 AND discount = 17100;'
           WHEN id = 371 AND cost <= 0 AND name = 'Computer repair and maintenance' THEN
             format('UPDATE tbl_product SET cost = %s, discount = %s WHERE id = 371 AND cost = 2000 AND discount = 0;', cost, discount)
           ELSE format('UPDATE tbl_product SET discount = %s WHERE id = %s AND discount = 0;', discount, id) END
    FROM tbl_product
   WHERE (id = 130 AND cost = 35100 AND discount = -17100)
      OR (id = 371 AND cost <= 0 AND name = 'Computer repair and maintenance')
      OR discount < 0 OR (cost > 0 AND discount >= cost)
  UNION ALL
  SELECT id, 4, format('UPDATE tbl_product SET status = 1 WHERE id = %s AND status = 0;', id)
    FROM tbl_product
   WHERE cost <= 0 AND status = 1 AND NOT (id = 371 AND name = 'Computer repair and maintenance')
) s ORDER BY id, n;
\echo COMMIT;
