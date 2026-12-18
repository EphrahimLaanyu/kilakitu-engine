-- Read-only. Lists every product fix-product-data.sql would change, as the
-- data stands right now. Same "bad row" rule as the fix and the undo file.
--   sudo -u postgres psql -X -d kilakitu < preview-product-fix.sql
SELECT id, left(name, 50) AS name, rating, quantity, cost, discount, status,
       concat_ws(', ',
         CASE WHEN rating > 5 THEN 'rating '||rating||' -> 5'
              WHEN rating < 0 THEN 'rating '||rating||' -> 0' END,
         CASE WHEN quantity < 0 THEN 'stock '||quantity||' -> 0' END,
         CASE WHEN id = 130 AND cost = 35100 AND discount = -17100 THEN 'discount -17100 -> 17100 (sells at 18000)'
              WHEN id = 371 AND cost <= 0 AND name = 'Computer repair and maintenance' THEN 'price '||cost||' -> 2000, discount '||discount||' -> 0'
              WHEN discount < 0 OR (cost > 0 AND discount >= cost) THEN 'discount '||discount||' -> 0' END,
         CASE WHEN cost <= 0 AND status = 1
               AND NOT (id = 371 AND name = 'Computer repair and maintenance') THEN 'hidden (no price)' END) AS will_change
FROM tbl_product
WHERE rating > 5 OR rating < 0 OR quantity < 0 OR discount < 0
   OR (cost > 0 AND discount >= cost) OR (cost <= 0 AND status = 1)
   OR (id = 371 AND cost <= 0 AND name = 'Computer repair and maintenance')
ORDER BY id;
