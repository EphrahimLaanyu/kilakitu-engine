-- V20: prove a delivery reached the person it was meant for.
--
-- THE PROBLEM
-- Today a rider marks an order DELIVERED and that is the end of it. Nothing
-- distinguishes a parcel handed to the customer from one that was kept, sold,
-- or left with whoever answered the door. For pay-on-delivery orders the same
-- click also asserts that cash was collected. The shop has no way to tell the
-- difference, and no evidence either way when a customer says it never came.
--
-- HOW THE CODE WORKS
-- When an order is DISPATCHED the engine makes a six-digit code, texts it to
-- the customer, and stores only a hash. To mark the order DELIVERED the rider
-- must type the code the customer reads out. The rider is never shown it, by
-- any screen or any endpoint - that is the entire point of the mechanism.
--
-- WHY A HASH AND NOT THE CODE
-- Anyone who can read this table could otherwise confirm every pending
-- delivery without leaving their desk. The hash means the code exists in two
-- places only: the customer's phone, and the moment they say it aloud. It also
-- means the shop cannot look a code up for a rider who asks nicely, which is
-- how this kind of control usually dies.
--
-- WHY THE ATTEMPT COUNTER MATTERS
-- Six digits is a million combinations, which sounds ample - but a rider does
-- not need to guess a particular code, only to get one order through. Left
-- unlimited, a script would walk it in minutes. Five wrong tries locks the
-- order and a manager must override with a written reason.

ALTER TABLE tbl_order ADD COLUMN IF NOT EXISTS deliverycodehash        character varying(100);
ALTER TABLE tbl_order ADD COLUMN IF NOT EXISTS deliverycodeissuedat    timestamp(6) without time zone;
ALTER TABLE tbl_order ADD COLUMN IF NOT EXISTS deliverycodeattempts    integer;
ALTER TABLE tbl_order ADD COLUMN IF NOT EXISTS deliverycodelockeduntil timestamp(6) without time zone;
ALTER TABLE tbl_order ADD COLUMN IF NOT EXISTS deliverycodesentcount   integer;
ALTER TABLE tbl_order ADD COLUMN IF NOT EXISTS deliverycodelastsentat  timestamp(6) without time zone;
ALTER TABLE tbl_order ADD COLUMN IF NOT EXISTS deliveryconfirmedat     timestamp(6) without time zone;
ALTER TABLE tbl_order ADD COLUMN IF NOT EXISTS deliveryconfirmedby     character varying(150);
ALTER TABLE tbl_order ADD COLUMN IF NOT EXISTS deliveryoverridereason  character varying(500);

-- Existing orders get zeroed counters rather than NULL, so the first attempt
-- on an old order is attempt 1 and not an arithmetic surprise.
UPDATE tbl_order SET deliverycodeattempts  = 0 WHERE deliverycodeattempts  IS NULL;
UPDATE tbl_order SET deliverycodesentcount = 0 WHERE deliverycodesentcount IS NULL;

-- Orders already delivered before this feature existed keep their history:
-- they are left with no code and no confirmation, which reads correctly as
-- "delivered under the old rules" rather than pretending they were verified.

-- The rider's screen asks "which orders am I delivering", which is this.
CREATE INDEX IF NOT EXISTS idx_order_awaiting_delivery
    ON tbl_order (fulfilmentstatus, fulfilmentupdatedat)
    WHERE deliveryconfirmedat IS NULL;
