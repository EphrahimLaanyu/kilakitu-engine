-- V16: timed deals, promo codes, a watchlist with SMS alerts, and pay on
-- delivery chosen per delivery zone.
--
-- Everything here is additive. Existing orders, products and zones keep
-- exactly the behaviour they had: no deal or promo exists until staff create
-- one, and every existing zone keeps pay on delivery (payondelivery = true).
--
-- Times are "timestamp without time zone" in the engine's clock, like every
-- other timestamp in this schema. The API turns them into ISO-8601 instants.

-- --- timed deals ---------------------------------------------------------------
-- A deal sells one product at dealprice between startsat and endsat. maxunits,
-- when set, caps how many units are sold at that price; soldunits counts them
-- and is given back when an order's stock is released (cancelled, expired,
-- payment failed), exactly like the stock itself.
CREATE TABLE IF NOT EXISTS public.tbl_deal (
    id          serial PRIMARY KEY,
    productfk   integer NOT NULL REFERENCES public.tbl_product (id) ON DELETE CASCADE,
    title       character varying(120),
    dealprice   integer NOT NULL,
    startsat    timestamp(6) without time zone NOT NULL,
    endsat      timestamp(6) without time zone NOT NULL,
    maxunits    integer,
    soldunits   integer NOT NULL DEFAULT 0,
    status      integer NOT NULL DEFAULT 1,
    createdby   character varying(150),
    createdat   timestamp(6) without time zone,
    CONSTRAINT ck_deal_window CHECK (endsat > startsat),
    CONSTRAINT ck_deal_price  CHECK (dealprice > 0),
    CONSTRAINT ck_deal_sold   CHECK (soldunits >= 0),
    CONSTRAINT ck_deal_cap    CHECK (maxunits IS NULL OR maxunits > 0)
);
CREATE INDEX IF NOT EXISTS idx_deal_product_live ON public.tbl_deal (productfk, startsat, endsat) WHERE status = 1;
CREATE INDEX IF NOT EXISTS idx_deal_ends ON public.tbl_deal (endsat) WHERE status = 1;

-- The order line remembers the deal it was sold under, so a cancelled order
-- can give its units back to that deal, and the price it was sold at.
ALTER TABLE public.tbl_order_details ADD COLUMN IF NOT EXISTS dealfk integer;

-- --- promo codes ---------------------------------------------------------------
-- kind PERCENT (amount 1-90 percent) or FIXED (amount in shillings). uses counts live
-- redemptions; a released order gives its use back. perphonelimit is per
-- customer account (guests have one account per phone number).
CREATE TABLE IF NOT EXISTS public.tbl_promo_code (
    id            serial PRIMARY KEY,
    code          character varying(40) NOT NULL UNIQUE,
    description   character varying(200),
    kind          character varying(10) NOT NULL,
    amount        integer NOT NULL,
    minspend      integer NOT NULL DEFAULT 0,
    maxdiscount   integer,
    startsat      timestamp(6) without time zone NOT NULL,
    endsat        timestamp(6) without time zone NOT NULL,
    maxuses       integer,
    uses          integer NOT NULL DEFAULT 0,
    perphonelimit integer NOT NULL DEFAULT 1,
    includedeals  boolean NOT NULL DEFAULT false,
    status        integer NOT NULL DEFAULT 1,
    createdby     character varying(150),
    createdat     timestamp(6) without time zone,
    CONSTRAINT ck_promo_kind   CHECK (kind IN ('PERCENT', 'FIXED')),
    CONSTRAINT ck_promo_window CHECK (endsat > startsat),
    CONSTRAINT ck_promo_uses   CHECK (uses >= 0)
);

CREATE TABLE IF NOT EXISTS public.tbl_promo_redemption (
    id        serial PRIMARY KEY,
    promofk   integer NOT NULL REFERENCES public.tbl_promo_code (id),
    orderfk   integer NOT NULL UNIQUE,
    userfk    integer NOT NULL,
    discount  integer NOT NULL,
    released  boolean NOT NULL DEFAULT false,
    createdat timestamp(6) without time zone
);
CREATE INDEX IF NOT EXISTS idx_promo_redemption_user ON public.tbl_promo_redemption (promofk, userfk) WHERE released = false;

ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS promocode     character varying(40);
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS promodiscount integer DEFAULT 0;

-- --- watchlist -----------------------------------------------------------------
-- baselineprice is the lowest price the customer has been told about (the
-- price when they started watching, then each price-drop alert). wasinstock is
-- what the last check saw, so "back in stock" fires on the change only.
CREATE TABLE IF NOT EXISTS public.tbl_watch (
    id             serial PRIMARY KEY,
    userfk         integer NOT NULL,
    productfk      integer NOT NULL REFERENCES public.tbl_product (id) ON DELETE CASCADE,
    notifyrestock  boolean NOT NULL DEFAULT true,
    notifyprice    boolean NOT NULL DEFAULT true,
    baselineprice  integer NOT NULL,
    wasinstock     boolean NOT NULL,
    lastnotifiedat timestamp(6) without time zone,
    createdat      timestamp(6) without time zone,
    CONSTRAINT uq_watch_user_product UNIQUE (userfk, productfk)
);
CREATE INDEX IF NOT EXISTS idx_watch_product ON public.tbl_watch (productfk);

-- One row per SMS the watchlist sent, for the admin and for throttling.
CREATE TABLE IF NOT EXISTS public.tbl_watch_alert (
    id        serial PRIMARY KEY,
    watchfk   integer NOT NULL,
    userfk    integer NOT NULL,
    productfk integer NOT NULL,
    kind      character varying(20) NOT NULL,
    price     integer NOT NULL,
    sentat    timestamp(6) without time zone NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_watch_alert_sent ON public.tbl_watch_alert (sentat);

-- --- pay on delivery per zone --------------------------------------------------
-- true keeps today's behaviour for every existing zone. Staff switch it off
-- per zone in the admin (Delivery zones), e.g. to allow cash only in Nairobi.
ALTER TABLE public.tbl_delivery_zone ADD COLUMN IF NOT EXISTS payondelivery boolean NOT NULL DEFAULT true;

-- --- settings ------------------------------------------------------------------
INSERT INTO tbl_setting (skey, svalue, updatedat, updatedby) VALUES
    ('promo.enabled',              'true', now(), 'migration'),
    ('watchlist.sms_enabled',      'true', now(), 'migration'),
    ('watchlist.max_sms_per_run',  '200',  now(), 'migration')
ON CONFLICT (skey) DO NOTHING;
