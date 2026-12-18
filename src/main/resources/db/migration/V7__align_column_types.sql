-- V7: make tbl_product_subcategory2.id an integer, like every other live table.
--
-- WHY
-- The new engine runs Hibernate in validate mode, which refuses to start when a
-- column's type disagrees with its entity. ProductSubCategory declares:
--
--     @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
--     private int id;
--
-- while the live column is bigserial. Start-up fails with
-- "wrong column type encountered in column [id] in table [tbl_product_subcategory2];
--  found [bigserial (BIGINT)], but expecting [integer (INTEGER)]"
-- and the site does not come up at all.
--
-- WHICH SIDE IS WRONG
-- The column. Every table this shop actually uses is integer - tbl_product,
-- tbl_order, tbl_user, tbl_product_category, and its own sibling
-- tbl_product_subcategory. The only other bigint tables are permission, role,
-- user2, tbl_product_image and tbl_landing_page, all of which hold zero rows
-- and are unused. This one is an accident from an earlier schema.
--
-- SAFETY
-- The table holds 32 rows with small ids, so nothing can overflow an integer.
-- No foreign key references this column, so no dependent type has to change
-- with it. The conversion is checked below rather than assumed.

DO $$
DECLARE
    max_id bigint;
    col_type text;
BEGIN
    SELECT data_type INTO col_type
    FROM information_schema.columns
    WHERE table_schema = 'public'
      AND table_name = 'tbl_product_subcategory2'
      AND column_name = 'id';

    IF col_type IS NULL THEN
        RAISE NOTICE 'tbl_product_subcategory2 not present; nothing to align.';
        RETURN;
    END IF;

    IF col_type = 'integer' THEN
        RAISE NOTICE 'tbl_product_subcategory2.id is already integer.';
        RETURN;
    END IF;

    -- Refuse rather than silently truncate somebody's data.
    SELECT COALESCE(MAX(id), 0) INTO max_id FROM public.tbl_product_subcategory2;
    IF max_id > 2147483647 THEN
        RAISE EXCEPTION 'tbl_product_subcategory2.id reaches % - too large for integer. '
                        'Widen the entity to long instead of narrowing this column.', max_id;
    END IF;

    ALTER TABLE public.tbl_product_subcategory2 ALTER COLUMN id TYPE integer;

    -- The owning sequence stays bigint otherwise, and would hand out values the
    -- column can no longer hold once it passed 2^31.
    ALTER SEQUENCE IF EXISTS public.tbl_product_subcategory2_id_seq AS integer;

    RAISE NOTICE 'tbl_product_subcategory2.id converted to integer (max id was %).', max_id;
END $$;
