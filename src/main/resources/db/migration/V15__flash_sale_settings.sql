-- V15: levers for a flash sale, and better matching of late M-Pesa payments.
--
-- 1. Two shop settings staff can change in the admin (Settings), both read at
--    the moment they matter rather than at start-up:
--      checkout.pay_on_delivery_enabled  - off during a flash sale, so nobody can
--                                          hold stock without paying;
--      checkout.unpaid_hold_minutes      - how long an unpaid M-Pesa order keeps
--                                          its stock (was a fixed 30 minutes).
--    The defaults keep today's behaviour exactly.
--
-- 2. tbl_payment.payerphone: the phone an STK prompt was sent to. When Safaricom
--    pays a prompt whose reply we never received, the payment is matched to its
--    order by amount; with many same-priced orders in a sale the amount alone
--    matched several and the payment went unmatched. The phone tells them apart.
--    Nullable; existing rows simply have none.

ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS payerphone character varying(20);

INSERT INTO tbl_setting (skey, svalue, updatedat, updatedby) VALUES
    ('checkout.pay_on_delivery_enabled', 'true', now(), 'migration'),
    ('checkout.unpaid_hold_minutes',     '30',   now(), 'migration')
ON CONFLICT (skey) DO NOTHING;
