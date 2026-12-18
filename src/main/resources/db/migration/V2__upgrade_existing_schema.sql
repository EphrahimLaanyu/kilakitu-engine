-- V2: bring an EXISTING KilaKitu database up to the V1 schema.
--
-- On a brand-new database V1 has just built everything, so every statement
-- here is a no-op. On the live database (baselined at V1 by Flyway without
-- running it) this adds whatever the older engine never created: missing
-- tables, missing columns, sequences. It never drops or rewrites data.
--
-- NOT NULL columns added to tables that already hold rows get a default
-- (0 / false) so existing rows stay valid. Unique and foreign-key constraints
-- are added only when absent, and skipped with a NOTICE if existing data
-- breaks them (Hibernate validate does not need them; the NOTICE tells you to
-- clean the data). Generated from V1 by the gen script on 19 Sep 2026.

-- The stale one-product-per-classification constraint from the old
-- @OneToOne mapping (see kilakitu-schema-fix.sql). Blocks a second product
-- being saved into the same collection.
DO $$
DECLARE c text;
BEGIN
  FOR c IN SELECT conname FROM pg_constraint
           WHERE conrelid = to_regclass('public.tbl_product')
             AND contype = 'u'
             AND pg_get_constraintdef(oid) = 'UNIQUE (classificationfk)'
  LOOP
    EXECUTE format('ALTER TABLE public.tbl_product DROP CONSTRAINT %I', c);
    RAISE NOTICE 'Dropped stale constraint % on tbl_product', c;
  END LOOP;
END $$;

-- Sequences ---------------------------------------------------------------
CREATE SEQUENCE IF NOT EXISTS public.tbl_blog_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_classification_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_delivery_zone_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_landing_page_content_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_lipa_mdogo_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_order_details_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_order_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_order_log_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_order_status_history_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_paybill_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_payment_activity_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_payment_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_product_category_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_product_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_product_images_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_product_subcategory2_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_review_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_token_seq
    START WITH 1
    INCREMENT BY 50
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_trusted_device_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;
CREATE SEQUENCE IF NOT EXISTS public.tbl_user_seq
    START WITH 1
    INCREMENT BY 50
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

-- Tables that do not exist yet ---------------------------------------------
CREATE TABLE IF NOT EXISTS public.tbl_classification (
    id integer NOT NULL,
    icon character varying(255),
    name character varying(255),
    priority integer NOT NULL,
    status integer NOT NULL
);

CREATE TABLE IF NOT EXISTS public.tbl_delivery_zone (
    id integer NOT NULL,
    code character varying(255),
    estimate character varying(255),
    fee integer NOT NULL,
    freedeliveryabove integer NOT NULL,
    name character varying(255),
    priority integer NOT NULL,
    status integer NOT NULL
);

CREATE TABLE IF NOT EXISTS public.tbl_landing_page_content (
    id integer NOT NULL,
    description character varying(255),
    images jsonb,
    name character varying(255),
    status integer NOT NULL
);

CREATE TABLE IF NOT EXISTS public.tbl_lipa_mdogo (
    id integer NOT NULL,
    datecreated timestamp(6) without time zone,
    file character varying(255),
    institution character varying(255),
    name character varying(255),
    phone character varying(255),
    placeofwork character varying(255),
    refereephone character varying(255),
    residence character varying(255),
    status integer NOT NULL
);

CREATE TABLE IF NOT EXISTS public.tbl_order (
    id integer NOT NULL,
    amountpaid integer NOT NULL,
    balance integer NOT NULL,
    deliveryaddress character varying(255),
    deliveryfee integer NOT NULL,
    deliveryzone character varying(255),
    fulfilmentnote character varying(500),
    fulfilmentstatus character varying(255),
    fulfilmentupdatedat timestamp(6) without time zone,
    offer integer NOT NULL,
    orderdate timestamp(6) without time zone,
    orderid character varying(255),
    paybillref character varying(255),
    paymenttag character varying(255),
    platform character varying(255),
    productid character varying(255),
    quantities character varying(255),
    reviewrequestedat timestamp(6) without time zone,
    saleagent character varying(255),
    status integer NOT NULL,
    stockreleased boolean,
    totalcost integer NOT NULL,
    userfk integer NOT NULL
);

CREATE TABLE IF NOT EXISTS public.tbl_order_details (
    id integer NOT NULL,
    orderfk integer NOT NULL,
    productfk integer NOT NULL,
    quantity integer NOT NULL
);

CREATE TABLE IF NOT EXISTS public.tbl_order_log (
    id integer NOT NULL,
    amount integer NOT NULL,
    orderdate timestamp(6) without time zone,
    phone character varying(255),
    products character varying(255)
);

CREATE TABLE IF NOT EXISTS public.tbl_order_status_history (
    id integer NOT NULL,
    changedat timestamp(6) without time zone,
    changedby character varying(255),
    fromstatus character varying(255),
    note character varying(500),
    orderfk integer NOT NULL,
    tostatus character varying(255)
);

CREATE TABLE IF NOT EXISTS public.tbl_paybill (
    id integer NOT NULL,
    billrefnumber character varying(255),
    businessshortcode character varying(255),
    datecreated timestamp(6) without time zone,
    firstname character varying(255),
    msisdn character varying(255),
    orgaccountbalance integer NOT NULL,
    transactiontype character varying(255),
    transamount integer NOT NULL,
    transid character varying(255),
    transtime character varying(255)
);

CREATE TABLE IF NOT EXISTS public.tbl_payment (
    id integer NOT NULL,
    amount integer NOT NULL,
    customerfirebasetoken character varying(255),
    hostfirebasetoken character varying(255),
    mpesaexpressamount character varying(255),
    mpesaexpresscheckoutrequestid character varying(255),
    mpesaexpressmerchantrequestid character varying(255),
    mpesaexpressreceiptnumber character varying(255),
    mpesaexpressresponsecode character varying(255),
    mpesaexpressresponsedescription character varying(255),
    mpesaexpresstransactiondate character varying(255),
    orderfk integer NOT NULL,
    paymentreceipt character varying(255),
    paymentstatus character varying(255),
    paymenttag character varying(255),
    platform character varying(255),
    processingdate timestamp(6) without time zone,
    status character varying(255),
    transactionid character varying(255),
    userfk integer NOT NULL
);

CREATE TABLE IF NOT EXISTS public.tbl_payment_activity (
    id integer NOT NULL,
    amount double precision NOT NULL,
    datecreated timestamp(6) without time zone,
    description character varying(255),
    orderfk integer NOT NULL,
    platform character varying(255),
    status integer NOT NULL,
    title character varying(255),
    userfk integer NOT NULL
);

CREATE TABLE IF NOT EXISTS public.tbl_product (
    id integer NOT NULL,
    about character varying(255),
    brand character varying(255),
    category character varying(255),
    color character varying(255),
    condition character varying(255),
    cost integer NOT NULL,
    coverimage character varying(255),
    datecreated timestamp(6) without time zone,
    delivery_estimate character varying(255),
    description character varying(255),
    dimensions character varying(255),
    discount integer NOT NULL,
    extras jsonb,
    latitude double precision NOT NULL,
    location character varying(255),
    longitude double precision NOT NULL,
    memory character varying(255),
    name character varying(255),
    processor character varying(255),
    quantity integer NOT NULL,
    rating integer NOT NULL,
    ratingaverage double precision,
    ratingcount integer,
    return_policy character varying(255),
    screen_size character varying(255),
    seller_notes character varying(255),
    sellerfk integer,
    status integer NOT NULL,
    storage character varying(255),
    subcategory character varying(255),
    warranty character varying(255),
    weight integer NOT NULL,
    classificationfk integer
);

CREATE TABLE IF NOT EXISTS public.tbl_product_category (
    id integer NOT NULL,
    name character varying(255),
    status integer NOT NULL
);

CREATE TABLE IF NOT EXISTS public.tbl_product_images (
    id integer NOT NULL,
    name character varying(255),
    productfk integer NOT NULL
);

CREATE TABLE IF NOT EXISTS public.tbl_product_subcategory2 (
    id integer NOT NULL,
    icon character varying(255),
    name character varying(255),
    priority integer NOT NULL,
    productcategoryfk integer NOT NULL,
    status integer NOT NULL
);

CREATE TABLE IF NOT EXISTS public.tbl_review (
    id integer NOT NULL,
    body character varying(2000),
    createdat timestamp(6) without time zone,
    orderfk integer NOT NULL,
    productfk integer NOT NULL,
    rating integer NOT NULL,
    reviewername character varying(80),
    status integer NOT NULL,
    title character varying(120),
    userfk integer NOT NULL
);

CREATE TABLE IF NOT EXISTS public.tbl_token (
    id integer NOT NULL,
    expired boolean NOT NULL,
    revoked boolean NOT NULL,
    token character varying(255),
    tokentype character varying(255),
    userid integer,
    CONSTRAINT tbl_token_tokentype_check CHECK (((tokentype)::text = 'BEARER'::text))
);

CREATE TABLE IF NOT EXISTS public.tbl_trusted_device (
    id integer NOT NULL,
    createdat timestamp(6) without time zone,
    expiresat timestamp(6) without time zone,
    label character varying(255),
    lastip character varying(255),
    lastusedat timestamp(6) without time zone,
    tokenhash character varying(128),
    userfk integer NOT NULL
);

CREATE TABLE IF NOT EXISTS public.tbl_user (
    id integer NOT NULL,
    datecreated timestamp(6) without time zone,
    email character varying(255),
    lipamdogomdogo integer NOT NULL,
    logincode character varying(255),
    logincode_attempts integer,
    logincode_expires_at timestamp(6) without time zone,
    logincode_last_sent_at timestamp(6) without time zone,
    name character varying(255),
    otp character varying(255),
    otp_attempts integer,
    otp_expires_at timestamp(6) without time zone,
    otp_forgot_password_attempts integer,
    otp_forgot_password_expires_at timestamp(6) without time zone,
    otp_forgot_password_last_sent_at timestamp(6) without time zone,
    otp_last_sent_at timestamp(6) without time zone,
    otpforgotpassword character varying(255),
    password character varying(255),
    paybillref character varying(255),
    phone character varying(255),
    role character varying(255),
    roles character varying(255),
    status integer NOT NULL,
    CONSTRAINT tbl_user_role_check CHECK (((role)::text = ANY ((ARRAY['USER'::character varying, 'ADMIN'::character varying, 'MANAGER'::character varying])::text[])))
);

-- Columns the older engine never created ------------------------------------
ALTER TABLE public.tbl_classification ADD COLUMN IF NOT EXISTS icon character varying(255);
ALTER TABLE public.tbl_classification ADD COLUMN IF NOT EXISTS name character varying(255);
ALTER TABLE public.tbl_classification ADD COLUMN IF NOT EXISTS priority integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_classification ADD COLUMN IF NOT EXISTS status integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_delivery_zone ADD COLUMN IF NOT EXISTS code character varying(255);
ALTER TABLE public.tbl_delivery_zone ADD COLUMN IF NOT EXISTS estimate character varying(255);
ALTER TABLE public.tbl_delivery_zone ADD COLUMN IF NOT EXISTS fee integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_delivery_zone ADD COLUMN IF NOT EXISTS freedeliveryabove integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_delivery_zone ADD COLUMN IF NOT EXISTS name character varying(255);
ALTER TABLE public.tbl_delivery_zone ADD COLUMN IF NOT EXISTS priority integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_delivery_zone ADD COLUMN IF NOT EXISTS status integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_landing_page_content ADD COLUMN IF NOT EXISTS description character varying(255);
ALTER TABLE public.tbl_landing_page_content ADD COLUMN IF NOT EXISTS images jsonb;
ALTER TABLE public.tbl_landing_page_content ADD COLUMN IF NOT EXISTS name character varying(255);
ALTER TABLE public.tbl_landing_page_content ADD COLUMN IF NOT EXISTS status integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_lipa_mdogo ADD COLUMN IF NOT EXISTS datecreated timestamp(6) without time zone;
ALTER TABLE public.tbl_lipa_mdogo ADD COLUMN IF NOT EXISTS file character varying(255);
ALTER TABLE public.tbl_lipa_mdogo ADD COLUMN IF NOT EXISTS institution character varying(255);
ALTER TABLE public.tbl_lipa_mdogo ADD COLUMN IF NOT EXISTS name character varying(255);
ALTER TABLE public.tbl_lipa_mdogo ADD COLUMN IF NOT EXISTS phone character varying(255);
ALTER TABLE public.tbl_lipa_mdogo ADD COLUMN IF NOT EXISTS placeofwork character varying(255);
ALTER TABLE public.tbl_lipa_mdogo ADD COLUMN IF NOT EXISTS refereephone character varying(255);
ALTER TABLE public.tbl_lipa_mdogo ADD COLUMN IF NOT EXISTS residence character varying(255);
ALTER TABLE public.tbl_lipa_mdogo ADD COLUMN IF NOT EXISTS status integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS amountpaid integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS balance integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS deliveryaddress character varying(255);
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS deliveryfee integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS deliveryzone character varying(255);
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS fulfilmentnote character varying(500);
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS fulfilmentstatus character varying(255);
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS fulfilmentupdatedat timestamp(6) without time zone;
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS offer integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS orderdate timestamp(6) without time zone;
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS orderid character varying(255);
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS paybillref character varying(255);
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS paymenttag character varying(255);
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS platform character varying(255);
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS productid character varying(255);
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS quantities character varying(255);
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS reviewrequestedat timestamp(6) without time zone;
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS saleagent character varying(255);
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS status integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS stockreleased boolean;
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS totalcost integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_order ADD COLUMN IF NOT EXISTS userfk integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_order_details ADD COLUMN IF NOT EXISTS orderfk integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_order_details ADD COLUMN IF NOT EXISTS productfk integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_order_details ADD COLUMN IF NOT EXISTS quantity integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_order_log ADD COLUMN IF NOT EXISTS amount integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_order_log ADD COLUMN IF NOT EXISTS orderdate timestamp(6) without time zone;
ALTER TABLE public.tbl_order_log ADD COLUMN IF NOT EXISTS phone character varying(255);
ALTER TABLE public.tbl_order_log ADD COLUMN IF NOT EXISTS products character varying(255);
ALTER TABLE public.tbl_order_status_history ADD COLUMN IF NOT EXISTS changedat timestamp(6) without time zone;
ALTER TABLE public.tbl_order_status_history ADD COLUMN IF NOT EXISTS changedby character varying(255);
ALTER TABLE public.tbl_order_status_history ADD COLUMN IF NOT EXISTS fromstatus character varying(255);
ALTER TABLE public.tbl_order_status_history ADD COLUMN IF NOT EXISTS note character varying(500);
ALTER TABLE public.tbl_order_status_history ADD COLUMN IF NOT EXISTS orderfk integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_order_status_history ADD COLUMN IF NOT EXISTS tostatus character varying(255);
ALTER TABLE public.tbl_paybill ADD COLUMN IF NOT EXISTS billrefnumber character varying(255);
ALTER TABLE public.tbl_paybill ADD COLUMN IF NOT EXISTS businessshortcode character varying(255);
ALTER TABLE public.tbl_paybill ADD COLUMN IF NOT EXISTS datecreated timestamp(6) without time zone;
ALTER TABLE public.tbl_paybill ADD COLUMN IF NOT EXISTS firstname character varying(255);
ALTER TABLE public.tbl_paybill ADD COLUMN IF NOT EXISTS msisdn character varying(255);
ALTER TABLE public.tbl_paybill ADD COLUMN IF NOT EXISTS orgaccountbalance integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_paybill ADD COLUMN IF NOT EXISTS transactiontype character varying(255);
ALTER TABLE public.tbl_paybill ADD COLUMN IF NOT EXISTS transamount integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_paybill ADD COLUMN IF NOT EXISTS transid character varying(255);
ALTER TABLE public.tbl_paybill ADD COLUMN IF NOT EXISTS transtime character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS amount integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS customerfirebasetoken character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS hostfirebasetoken character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS mpesaexpressamount character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS mpesaexpresscheckoutrequestid character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS mpesaexpressmerchantrequestid character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS mpesaexpressreceiptnumber character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS mpesaexpressresponsecode character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS mpesaexpressresponsedescription character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS mpesaexpresstransactiondate character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS orderfk integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS paymentreceipt character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS paymentstatus character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS paymenttag character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS platform character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS processingdate timestamp(6) without time zone;
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS status character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS transactionid character varying(255);
ALTER TABLE public.tbl_payment ADD COLUMN IF NOT EXISTS userfk integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_payment_activity ADD COLUMN IF NOT EXISTS amount double precision NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_payment_activity ADD COLUMN IF NOT EXISTS datecreated timestamp(6) without time zone;
ALTER TABLE public.tbl_payment_activity ADD COLUMN IF NOT EXISTS description character varying(255);
ALTER TABLE public.tbl_payment_activity ADD COLUMN IF NOT EXISTS orderfk integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_payment_activity ADD COLUMN IF NOT EXISTS platform character varying(255);
ALTER TABLE public.tbl_payment_activity ADD COLUMN IF NOT EXISTS status integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_payment_activity ADD COLUMN IF NOT EXISTS title character varying(255);
ALTER TABLE public.tbl_payment_activity ADD COLUMN IF NOT EXISTS userfk integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS about character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS brand character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS category character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS color character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS condition character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS cost integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS coverimage character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS datecreated timestamp(6) without time zone;
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS delivery_estimate character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS description character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS dimensions character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS discount integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS extras jsonb;
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS latitude double precision NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS location character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS longitude double precision NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS memory character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS name character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS processor character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS quantity integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS rating integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS ratingaverage double precision;
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS ratingcount integer;
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS return_policy character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS screen_size character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS seller_notes character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS sellerfk integer;
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS status integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS storage character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS subcategory character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS warranty character varying(255);
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS weight integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS classificationfk integer;
ALTER TABLE public.tbl_product_category ADD COLUMN IF NOT EXISTS name character varying(255);
ALTER TABLE public.tbl_product_category ADD COLUMN IF NOT EXISTS status integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_product_images ADD COLUMN IF NOT EXISTS name character varying(255);
ALTER TABLE public.tbl_product_images ADD COLUMN IF NOT EXISTS productfk integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_product_subcategory2 ADD COLUMN IF NOT EXISTS icon character varying(255);
ALTER TABLE public.tbl_product_subcategory2 ADD COLUMN IF NOT EXISTS name character varying(255);
ALTER TABLE public.tbl_product_subcategory2 ADD COLUMN IF NOT EXISTS priority integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_product_subcategory2 ADD COLUMN IF NOT EXISTS productcategoryfk integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_product_subcategory2 ADD COLUMN IF NOT EXISTS status integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_review ADD COLUMN IF NOT EXISTS body character varying(2000);
ALTER TABLE public.tbl_review ADD COLUMN IF NOT EXISTS createdat timestamp(6) without time zone;
ALTER TABLE public.tbl_review ADD COLUMN IF NOT EXISTS orderfk integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_review ADD COLUMN IF NOT EXISTS productfk integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_review ADD COLUMN IF NOT EXISTS rating integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_review ADD COLUMN IF NOT EXISTS reviewername character varying(80);
ALTER TABLE public.tbl_review ADD COLUMN IF NOT EXISTS status integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_review ADD COLUMN IF NOT EXISTS title character varying(120);
ALTER TABLE public.tbl_review ADD COLUMN IF NOT EXISTS userfk integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_token ADD COLUMN IF NOT EXISTS expired boolean NOT NULL DEFAULT false;
ALTER TABLE public.tbl_token ADD COLUMN IF NOT EXISTS revoked boolean NOT NULL DEFAULT false;
ALTER TABLE public.tbl_token ADD COLUMN IF NOT EXISTS token character varying(255);
ALTER TABLE public.tbl_token ADD COLUMN IF NOT EXISTS tokentype character varying(255);
ALTER TABLE public.tbl_token ADD COLUMN IF NOT EXISTS userid integer;
ALTER TABLE public.tbl_trusted_device ADD COLUMN IF NOT EXISTS createdat timestamp(6) without time zone;
ALTER TABLE public.tbl_trusted_device ADD COLUMN IF NOT EXISTS expiresat timestamp(6) without time zone;
ALTER TABLE public.tbl_trusted_device ADD COLUMN IF NOT EXISTS label character varying(255);
ALTER TABLE public.tbl_trusted_device ADD COLUMN IF NOT EXISTS lastip character varying(255);
ALTER TABLE public.tbl_trusted_device ADD COLUMN IF NOT EXISTS lastusedat timestamp(6) without time zone;
ALTER TABLE public.tbl_trusted_device ADD COLUMN IF NOT EXISTS tokenhash character varying(128);
ALTER TABLE public.tbl_trusted_device ADD COLUMN IF NOT EXISTS userfk integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS datecreated timestamp(6) without time zone;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS email character varying(255);
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS lipamdogomdogo integer NOT NULL DEFAULT 0;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS logincode character varying(255);
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS logincode_attempts integer;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS logincode_expires_at timestamp(6) without time zone;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS logincode_last_sent_at timestamp(6) without time zone;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS name character varying(255);
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS otp character varying(255);
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS otp_attempts integer;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS otp_expires_at timestamp(6) without time zone;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS otp_forgot_password_attempts integer;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS otp_forgot_password_expires_at timestamp(6) without time zone;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS otp_forgot_password_last_sent_at timestamp(6) without time zone;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS otp_last_sent_at timestamp(6) without time zone;
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS otpforgotpassword character varying(255);
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS password character varying(255);
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS paybillref character varying(255);
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS phone character varying(255);
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS role character varying(255);
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS roles character varying(255);
ALTER TABLE public.tbl_user ADD COLUMN IF NOT EXISTS status integer NOT NULL DEFAULT 0;

-- id defaults and sequence ownership (only where the column has no default) --
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_blog' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_blog ALTER COLUMN id SET DEFAULT nextval('public.tbl_blog_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_blog_id_seq OWNED BY public.tbl_blog.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_classification' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_classification ALTER COLUMN id SET DEFAULT nextval('public.tbl_classification_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_classification_id_seq OWNED BY public.tbl_classification.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_delivery_zone' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_delivery_zone ALTER COLUMN id SET DEFAULT nextval('public.tbl_delivery_zone_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_delivery_zone_id_seq OWNED BY public.tbl_delivery_zone.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_landing_page_content' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_landing_page_content ALTER COLUMN id SET DEFAULT nextval('public.tbl_landing_page_content_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_landing_page_content_id_seq OWNED BY public.tbl_landing_page_content.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_lipa_mdogo' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_lipa_mdogo ALTER COLUMN id SET DEFAULT nextval('public.tbl_lipa_mdogo_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_lipa_mdogo_id_seq OWNED BY public.tbl_lipa_mdogo.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_order' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_order ALTER COLUMN id SET DEFAULT nextval('public.tbl_order_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_order_id_seq OWNED BY public.tbl_order.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_order_details' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_order_details ALTER COLUMN id SET DEFAULT nextval('public.tbl_order_details_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_order_details_id_seq OWNED BY public.tbl_order_details.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_order_log' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_order_log ALTER COLUMN id SET DEFAULT nextval('public.tbl_order_log_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_order_log_id_seq OWNED BY public.tbl_order_log.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_order_status_history' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_order_status_history ALTER COLUMN id SET DEFAULT nextval('public.tbl_order_status_history_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_order_status_history_id_seq OWNED BY public.tbl_order_status_history.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_paybill' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_paybill ALTER COLUMN id SET DEFAULT nextval('public.tbl_paybill_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_paybill_id_seq OWNED BY public.tbl_paybill.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_payment' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_payment ALTER COLUMN id SET DEFAULT nextval('public.tbl_payment_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_payment_id_seq OWNED BY public.tbl_payment.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_payment_activity' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_payment_activity ALTER COLUMN id SET DEFAULT nextval('public.tbl_payment_activity_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_payment_activity_id_seq OWNED BY public.tbl_payment_activity.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_product' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_product ALTER COLUMN id SET DEFAULT nextval('public.tbl_product_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_product_id_seq OWNED BY public.tbl_product.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_product_category' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_product_category ALTER COLUMN id SET DEFAULT nextval('public.tbl_product_category_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_product_category_id_seq OWNED BY public.tbl_product_category.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_product_images' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_product_images ALTER COLUMN id SET DEFAULT nextval('public.tbl_product_images_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_product_images_id_seq OWNED BY public.tbl_product_images.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_product_subcategory2' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_product_subcategory2 ALTER COLUMN id SET DEFAULT nextval('public.tbl_product_subcategory2_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_product_subcategory2_id_seq OWNED BY public.tbl_product_subcategory2.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_review' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_review ALTER COLUMN id SET DEFAULT nextval('public.tbl_review_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_review_id_seq OWNED BY public.tbl_review.id;
  END IF;
END $$;
DO $$ BEGIN
  IF (SELECT column_default IS NULL AND is_identity = 'NO' FROM information_schema.columns
      WHERE table_schema='public' AND table_name='tbl_trusted_device' AND column_name='id') THEN
    ALTER TABLE ONLY public.tbl_trusted_device ALTER COLUMN id SET DEFAULT nextval('public.tbl_trusted_device_id_seq'::regclass);
    ALTER SEQUENCE public.tbl_trusted_device_id_seq OWNED BY public.tbl_trusted_device.id;
  END IF;
END $$;

-- Sequences must start above the ids already in use --------------------------
-- (tbl_user_seq / tbl_token_seq are Hibernate pooled sequences, increment 50:
--  the next value hands out the block below it, so max(id) is the right floor.)
ALTER SEQUENCE public.tbl_blog_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_blog_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_blog) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_blog_id_seq);
ALTER SEQUENCE public.tbl_classification_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_classification_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_classification) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_classification_id_seq);
ALTER SEQUENCE public.tbl_delivery_zone_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_delivery_zone_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_delivery_zone) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_delivery_zone_id_seq);
ALTER SEQUENCE public.tbl_landing_page_content_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_landing_page_content_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_landing_page_content) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_landing_page_content_id_seq);
ALTER SEQUENCE public.tbl_lipa_mdogo_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_lipa_mdogo_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_lipa_mdogo) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_lipa_mdogo_id_seq);
ALTER SEQUENCE public.tbl_order_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_order_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_order) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_order_id_seq);
ALTER SEQUENCE public.tbl_order_details_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_order_details_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_order_details) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_order_details_id_seq);
ALTER SEQUENCE public.tbl_order_log_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_order_log_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_order_log) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_order_log_id_seq);
ALTER SEQUENCE public.tbl_order_status_history_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_order_status_history_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_order_status_history) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_order_status_history_id_seq);
ALTER SEQUENCE public.tbl_paybill_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_paybill_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_paybill) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_paybill_id_seq);
ALTER SEQUENCE public.tbl_payment_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_payment_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_payment) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_payment_id_seq);
ALTER SEQUENCE public.tbl_payment_activity_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_payment_activity_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_payment_activity) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_payment_activity_id_seq);
ALTER SEQUENCE public.tbl_product_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_product_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_product) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_product_id_seq);
ALTER SEQUENCE public.tbl_product_category_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_product_category_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_product_category) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_product_category_id_seq);
ALTER SEQUENCE public.tbl_product_images_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_product_images_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_product_images) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_product_images_id_seq);
ALTER SEQUENCE public.tbl_product_subcategory2_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_product_subcategory2_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_product_subcategory2) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_product_subcategory2_id_seq);
ALTER SEQUENCE public.tbl_review_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_review_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_review) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_review_id_seq);
ALTER SEQUENCE public.tbl_trusted_device_id_seq INCREMENT BY 1;
SELECT setval('public.tbl_trusted_device_id_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_trusted_device) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_trusted_device_id_seq);
ALTER SEQUENCE public.tbl_user_seq INCREMENT BY 50;
SELECT setval('public.tbl_user_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_user) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_user_seq);
ALTER SEQUENCE public.tbl_token_seq INCREMENT BY 50;
SELECT setval('public.tbl_token_seq', m) FROM (SELECT MAX(id) AS m FROM public.tbl_token) x WHERE m IS NOT NULL AND m > (SELECT last_value FROM public.tbl_token_seq);

-- Primary keys, unique and foreign keys, only when absent ---------------------
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_blog'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_blog ADD CONSTRAINT tbl_blog_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_blog_pkey on tbl_blog: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_classification'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_classification ADD CONSTRAINT tbl_classification_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_classification_pkey on tbl_classification: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_delivery_zone'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_delivery_zone ADD CONSTRAINT tbl_delivery_zone_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_delivery_zone_pkey on tbl_delivery_zone: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_landing_page_content'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_landing_page_content ADD CONSTRAINT tbl_landing_page_content_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_landing_page_content_pkey on tbl_landing_page_content: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_lipa_mdogo'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_lipa_mdogo ADD CONSTRAINT tbl_lipa_mdogo_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_lipa_mdogo_pkey on tbl_lipa_mdogo: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_order_details'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_order_details ADD CONSTRAINT tbl_order_details_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_order_details_pkey on tbl_order_details: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_order_log'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_order_log ADD CONSTRAINT tbl_order_log_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_order_log_pkey on tbl_order_log: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_order'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_order ADD CONSTRAINT tbl_order_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_order_pkey on tbl_order: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_order_status_history'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_order_status_history ADD CONSTRAINT tbl_order_status_history_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_order_status_history_pkey on tbl_order_status_history: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_paybill'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_paybill ADD CONSTRAINT tbl_paybill_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_paybill_pkey on tbl_paybill: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_payment_activity'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_payment_activity ADD CONSTRAINT tbl_payment_activity_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_payment_activity_pkey on tbl_payment_activity: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_payment'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_payment ADD CONSTRAINT tbl_payment_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_payment_pkey on tbl_payment: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_product_category'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_product_category ADD CONSTRAINT tbl_product_category_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_product_category_pkey on tbl_product_category: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_product_images'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_product_images ADD CONSTRAINT tbl_product_images_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_product_images_pkey on tbl_product_images: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_product'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_product ADD CONSTRAINT tbl_product_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_product_pkey on tbl_product: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_product_subcategory2'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_product_subcategory2 ADD CONSTRAINT tbl_product_subcategory2_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_product_subcategory2_pkey on tbl_product_subcategory2: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_review'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_review ADD CONSTRAINT tbl_review_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_review_pkey on tbl_review: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_token'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_token ADD CONSTRAINT tbl_token_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_token_pkey on tbl_token: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_trusted_device'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_trusted_device ADD CONSTRAINT tbl_trusted_device_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_trusted_device_pkey on tbl_trusted_device: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_user'::regclass AND contype='p') THEN
    ALTER TABLE ONLY public.tbl_user ADD CONSTRAINT tbl_user_pkey PRIMARY KEY (id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped tbl_user_pkey on tbl_user: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_trusted_device'::regclass AND pg_get_constraintdef(oid) = 'UNIQUE (tokenhash)') THEN
    ALTER TABLE ONLY public.tbl_trusted_device ADD CONSTRAINT uk_8s9cygiu5o8cie5yyxi47hwpg UNIQUE (tokenhash);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped uk_8s9cygiu5o8cie5yyxi47hwpg on tbl_trusted_device: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_token'::regclass AND pg_get_constraintdef(oid) = 'UNIQUE (token)') THEN
    ALTER TABLE ONLY public.tbl_token ADD CONSTRAINT uk_c5dy8rus7r6nkaicmi5cglfbt UNIQUE (token);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped uk_c5dy8rus7r6nkaicmi5cglfbt on tbl_token: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_delivery_zone'::regclass AND pg_get_constraintdef(oid) = 'UNIQUE (code)') THEN
    ALTER TABLE ONLY public.tbl_delivery_zone ADD CONSTRAINT uk_nuxqebpiw5cqe2qucc6udb3h8 UNIQUE (code);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped uk_nuxqebpiw5cqe2qucc6udb3h8 on tbl_delivery_zone: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_order_details'::regclass AND pg_get_constraintdef(oid) = 'FOREIGN KEY (productfk) REFERENCES tbl_product(id) ON DELETE CASCADE') THEN
    ALTER TABLE ONLY public.tbl_order_details ADD CONSTRAINT fk6a6ed580y7vxiif4bss8fohvs FOREIGN KEY (productfk) REFERENCES public.tbl_product(id) ON DELETE CASCADE;
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped fk6a6ed580y7vxiif4bss8fohvs on tbl_order_details: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_product_images'::regclass AND pg_get_constraintdef(oid) = 'FOREIGN KEY (productfk) REFERENCES tbl_product(id) ON DELETE CASCADE') THEN
    ALTER TABLE ONLY public.tbl_product_images ADD CONSTRAINT fk7o1bm3ealwxn0nev9shm0q512 FOREIGN KEY (productfk) REFERENCES public.tbl_product(id) ON DELETE CASCADE;
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped fk7o1bm3ealwxn0nev9shm0q512 on tbl_product_images: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_payment'::regclass AND pg_get_constraintdef(oid) = 'FOREIGN KEY (orderfk) REFERENCES tbl_order(id) ON DELETE CASCADE') THEN
    ALTER TABLE ONLY public.tbl_payment ADD CONSTRAINT fk7o25u0cpgwuc9q2y9pd3efo16 FOREIGN KEY (orderfk) REFERENCES public.tbl_order(id) ON DELETE CASCADE;
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped fk7o25u0cpgwuc9q2y9pd3efo16 on tbl_payment: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_payment_activity'::regclass AND pg_get_constraintdef(oid) = 'FOREIGN KEY (userfk) REFERENCES tbl_user(id) ON DELETE CASCADE') THEN
    ALTER TABLE ONLY public.tbl_payment_activity ADD CONSTRAINT fk83vbyrhcp37q7gme43han9qi1 FOREIGN KEY (userfk) REFERENCES public.tbl_user(id) ON DELETE CASCADE;
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped fk83vbyrhcp37q7gme43han9qi1 on tbl_payment_activity: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_product_subcategory2'::regclass AND pg_get_constraintdef(oid) = 'FOREIGN KEY (productcategoryfk) REFERENCES tbl_product_category(id) ON DELETE CASCADE') THEN
    ALTER TABLE ONLY public.tbl_product_subcategory2 ADD CONSTRAINT fkb6qcegduqp5ld27aykpi4jd8t FOREIGN KEY (productcategoryfk) REFERENCES public.tbl_product_category(id) ON DELETE CASCADE;
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped fkb6qcegduqp5ld27aykpi4jd8t on tbl_product_subcategory2: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_payment_activity'::regclass AND pg_get_constraintdef(oid) = 'FOREIGN KEY (orderfk) REFERENCES tbl_order(id) ON DELETE CASCADE') THEN
    ALTER TABLE ONLY public.tbl_payment_activity ADD CONSTRAINT fkf5b3qjgp6djx3xtv0ja8m2g7g FOREIGN KEY (orderfk) REFERENCES public.tbl_order(id) ON DELETE CASCADE;
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped fkf5b3qjgp6djx3xtv0ja8m2g7g on tbl_payment_activity: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_payment'::regclass AND pg_get_constraintdef(oid) = 'FOREIGN KEY (userfk) REFERENCES tbl_user(id) ON DELETE CASCADE') THEN
    ALTER TABLE ONLY public.tbl_payment ADD CONSTRAINT fknm81c4gyqbyv2nw7q1lo35wx2 FOREIGN KEY (userfk) REFERENCES public.tbl_user(id) ON DELETE CASCADE;
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped fknm81c4gyqbyv2nw7q1lo35wx2 on tbl_payment: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_order_details'::regclass AND pg_get_constraintdef(oid) = 'FOREIGN KEY (orderfk) REFERENCES tbl_order(id) ON DELETE CASCADE') THEN
    ALTER TABLE ONLY public.tbl_order_details ADD CONSTRAINT fko7ek2cjli5xf36bfa6l2d0eag FOREIGN KEY (orderfk) REFERENCES public.tbl_order(id) ON DELETE CASCADE;
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped fko7ek2cjli5xf36bfa6l2d0eag on tbl_order_details: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_token'::regclass AND pg_get_constraintdef(oid) = 'FOREIGN KEY (userid) REFERENCES tbl_user(id)') THEN
    ALTER TABLE ONLY public.tbl_token ADD CONSTRAINT fkot4amfbl3vvt0phhpydgux8gg FOREIGN KEY (userid) REFERENCES public.tbl_user(id);
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped fkot4amfbl3vvt0phhpydgux8gg on tbl_token: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_product'::regclass AND pg_get_constraintdef(oid) = 'FOREIGN KEY (classificationfk) REFERENCES tbl_classification(id) ON DELETE CASCADE') THEN
    ALTER TABLE ONLY public.tbl_product ADD CONSTRAINT fkpajapi3co2af1fiwqcxxue5n3 FOREIGN KEY (classificationfk) REFERENCES public.tbl_classification(id) ON DELETE CASCADE;
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped fkpajapi3co2af1fiwqcxxue5n3 on tbl_product: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.tbl_order'::regclass AND pg_get_constraintdef(oid) = 'FOREIGN KEY (userfk) REFERENCES tbl_user(id) ON DELETE CASCADE') THEN
    ALTER TABLE ONLY public.tbl_order ADD CONSTRAINT fktmj2t9xwdy9b7c3cbfnqayy46 FOREIGN KEY (userfk) REFERENCES public.tbl_user(id) ON DELETE CASCADE;
  END IF;
EXCEPTION WHEN others THEN
  RAISE NOTICE 'Skipped fktmj2t9xwdy9b7c3cbfnqayy46 on tbl_order: % (clean the data, then add it in a later migration)', SQLERRM;
END $$;
