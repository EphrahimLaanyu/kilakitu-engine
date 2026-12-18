-- V13: the retailer-credit side — accounts that buy at wholesale on credit.
--
-- WHAT THIS ADDS
-- Today every tbl_user is a consumer and every tbl_product has one price (cost,
-- less discount). The retailer side needs two things the schema does not yet
-- hold: which users are approved retailers and the credit limit they were given,
-- and a second (wholesale) price on the products sold to them.
--
-- WHY COLUMNS ON tbl_user RATHER THAN A NEW TABLE
-- A retailer is a user with a role and a limit, not a separate kind of record.
-- Approval is a state on that user, matching how status/role already live here.
-- The outstanding balance is deliberately NOT stored: it is summed from the
-- user's open credit orders at read time, so it can never drift from the orders
-- that are its only source of truth.
--
-- STATUS CODES (for reference; enforced in PaymentSettlement, not here)
-- Order.status already uses 1 awaiting-full-payment, 2 pay-on-delivery,
-- 3 awaiting-deposit, 4 payment-received, -1 failed. Credit adds two unused
-- codes: 5 credit-pending-approval, 6 credit-approved-unpaid. A credit order
-- fully paid down becomes 4, like any other settled order.

-- --- retailer account fields on the user -------------------------------------
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS retailerstatus     character varying(20);
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS creditlimit        integer DEFAULT 0;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS retailerappliedat  timestamp(6) without time zone;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS retailerapprovedat timestamp(6) without time zone;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS retailerapprovedby character varying(150);

-- Existing users are consumers, not retailers: leave retailerstatus NULL
-- (treated as "not a retailer") and the credit limit at 0. No backfill needed.

-- --- wholesale price on the product ------------------------------------------
-- NULL means "not sold to retailers": the retailer catalogue lists only products
-- that carry a wholesalecost. Kept as its own integer column (not folded into the
-- extras jsonb) so it can be queried, validated and indexed like cost.
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS wholesalecost integer;

-- --- retailer-side settings (reuses the V9 key/value settings table) ----------
INSERT INTO tbl_setting (skey, svalue, updatedat, updatedby) VALUES
    ('retailer.enabled',             'true',  now(), 'migration'),
    ('retailer.default_credit_limit','25000', now(), 'migration')
ON CONFLICT (skey) DO NOTHING;
