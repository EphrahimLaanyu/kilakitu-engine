-- V4: money and stock integrity (release review issues 1-5).
--
--  tbl_order.amountreceived  money Safaricom has verified (amountpaid stays
--                            "what the customer was asked to pay")
--  tbl_order.stockreserved   whether this order took stock off the shelf
--  tbl_payment.createdat / checkattempts / lastcheckedat
--                            drive the reconciler that settles payments whose
--                            callback never arrived
--
-- Existing orders: amountreceived is backfilled ONLY from payment rows that
-- were confirmed successful. An old order whose status says 4 but has no
-- successful payment is deliberately left at 0: under the old code a checkout
-- request could set status 4 itself, so status alone is not evidence of money.
-- stockreserved stays NULL on old orders; the code applies the old rules to them.

ALTER TABLE tbl_order   ADD COLUMN IF NOT EXISTS amountreceived integer;
ALTER TABLE tbl_order   ADD COLUMN IF NOT EXISTS stockreserved boolean;
ALTER TABLE tbl_payment ADD COLUMN IF NOT EXISTS createdat timestamp(6) without time zone;
ALTER TABLE tbl_payment ADD COLUMN IF NOT EXISTS checkattempts integer;
ALTER TABLE tbl_payment ADD COLUMN IF NOT EXISTS lastcheckedat timestamp(6) without time zone;

UPDATE tbl_order o
SET amountreceived = COALESCE((
        SELECT SUM(p.amount) FROM tbl_payment p
        WHERE p.orderfk = o.id AND lower(p.paymentstatus) = 'success'), 0)
WHERE o.amountreceived IS NULL;

-- Old payments still "pending" have no createdat, so the reconciler (which
-- only looks at payments with a createdat) leaves them alone rather than
-- querying Safaricom about months-old prompts.

CREATE INDEX IF NOT EXISTS idx_payment_pending ON tbl_payment (paymentstatus, createdat);
CREATE INDEX IF NOT EXISTS idx_order_unpaid_hold ON tbl_order (status, orderdate)
    WHERE stockreserved = true AND (stockreleased = false OR stockreleased IS NULL);

-- A paybill transaction is counted once. If old duplicates exist the constraint
-- is skipped (the code also checks) and a NOTICE says so.
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_indexes WHERE indexname = 'uq_paybill_transid') THEN
    CREATE UNIQUE INDEX uq_paybill_transid ON tbl_paybill (transid);
  END IF;
EXCEPTION WHEN unique_violation THEN
  RAISE NOTICE 'tbl_paybill has duplicate transid values; unique index skipped. Clean them up in a later migration.';
END $$;
