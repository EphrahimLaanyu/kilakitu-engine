-- V14: what the retailer-credit side needs beyond V13.
--
-- V13 added who is a retailer and their limit. Running it for real showed
-- three more things are needed before staff can actually approve anyone:
--
-- 1. The business name. Staff approve a shop, not a person; the application
--    form asks for it, and there was nowhere to keep it.
-- 2. A note staff can leave on a rejected or suspended account, so the
--    retailer is told why rather than just "no".
-- 3. The unit price on each order line. An ordinary order prices from the
--    product row, which is fine because it is paid at checkout. A credit order
--    is paid weeks later; if the wholesale price changes meanwhile, what the
--    retailer owes must not change with it. Null on every existing line, which
--    keeps every existing order pricing exactly as it does today.
--
-- All additive and nullable: no rewrite, no backfill, nothing existing changes.

ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS retailerbusiness character varying(150);
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS retailernote     character varying(255);

ALTER TABLE public.tbl_order_details ADD COLUMN IF NOT EXISTS unitprice integer;

-- The staff applications list filters on this; almost every row is NULL, so
-- a partial index stays tiny.
CREATE INDEX IF NOT EXISTS idx_user_retailerstatus
    ON public.tbl_user (retailerstatus) WHERE retailerstatus IS NOT NULL;

-- Credit orders are looked up per retailer by payment tag and status.
CREATE INDEX IF NOT EXISTS idx_order_user_tag_status
    ON public.tbl_order (userfk, paymenttag, status);

INSERT INTO tbl_setting (skey, svalue, updatedat, updatedby) VALUES
    ('retailer.max_units_per_line', '50', now(), 'migration'),
    ('retailer.pending_hold_hours', '48', now(), 'migration')
ON CONFLICT (skey) DO NOTHING;
