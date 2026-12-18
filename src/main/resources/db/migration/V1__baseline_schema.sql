-- V1: KilaKitu baseline schema.
-- Generated 19 Sep 2026 by scripts/make-baseline.sh: the engine built an empty
-- database with ddl-auto=update, then pg_dump --schema-only. psql
-- meta-commands and session SETs removed so Flyway can run it over JDBC.
-- Never edit this file once deployed; add a new V<n>__ file instead.

CREATE TABLE public.tbl_blog (
    id integer NOT NULL,
    articleimage character varying(255),
    datecreated timestamp(6) without time zone,
    description character varying(255),
    status integer NOT NULL,
    subtitle character varying(255),
    title character varying(255),
    username character varying(255)
);

CREATE SEQUENCE public.tbl_blog_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_blog_id_seq OWNED BY public.tbl_blog.id;

CREATE TABLE public.tbl_classification (
    id integer NOT NULL,
    icon character varying(255),
    name character varying(255),
    priority integer NOT NULL,
    status integer NOT NULL
);

CREATE SEQUENCE public.tbl_classification_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_classification_id_seq OWNED BY public.tbl_classification.id;

CREATE TABLE public.tbl_delivery_zone (
    id integer NOT NULL,
    code character varying(255),
    estimate character varying(255),
    fee integer NOT NULL,
    freedeliveryabove integer NOT NULL,
    name character varying(255),
    priority integer NOT NULL,
    status integer NOT NULL
);

CREATE SEQUENCE public.tbl_delivery_zone_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_delivery_zone_id_seq OWNED BY public.tbl_delivery_zone.id;

CREATE TABLE public.tbl_landing_page_content (
    id integer NOT NULL,
    description character varying(255),
    images jsonb,
    name character varying(255),
    status integer NOT NULL
);

CREATE SEQUENCE public.tbl_landing_page_content_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_landing_page_content_id_seq OWNED BY public.tbl_landing_page_content.id;

CREATE TABLE public.tbl_lipa_mdogo (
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

CREATE SEQUENCE public.tbl_lipa_mdogo_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_lipa_mdogo_id_seq OWNED BY public.tbl_lipa_mdogo.id;

CREATE TABLE public.tbl_order (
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

CREATE TABLE public.tbl_order_details (
    id integer NOT NULL,
    orderfk integer NOT NULL,
    productfk integer NOT NULL,
    quantity integer NOT NULL
);

CREATE SEQUENCE public.tbl_order_details_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_order_details_id_seq OWNED BY public.tbl_order_details.id;

CREATE SEQUENCE public.tbl_order_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_order_id_seq OWNED BY public.tbl_order.id;

CREATE TABLE public.tbl_order_log (
    id integer NOT NULL,
    amount integer NOT NULL,
    orderdate timestamp(6) without time zone,
    phone character varying(255),
    products character varying(255)
);

CREATE SEQUENCE public.tbl_order_log_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_order_log_id_seq OWNED BY public.tbl_order_log.id;

CREATE TABLE public.tbl_order_status_history (
    id integer NOT NULL,
    changedat timestamp(6) without time zone,
    changedby character varying(255),
    fromstatus character varying(255),
    note character varying(500),
    orderfk integer NOT NULL,
    tostatus character varying(255)
);

CREATE SEQUENCE public.tbl_order_status_history_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_order_status_history_id_seq OWNED BY public.tbl_order_status_history.id;

CREATE TABLE public.tbl_paybill (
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

CREATE SEQUENCE public.tbl_paybill_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_paybill_id_seq OWNED BY public.tbl_paybill.id;

CREATE TABLE public.tbl_payment (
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

CREATE TABLE public.tbl_payment_activity (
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

CREATE SEQUENCE public.tbl_payment_activity_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_payment_activity_id_seq OWNED BY public.tbl_payment_activity.id;

CREATE SEQUENCE public.tbl_payment_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_payment_id_seq OWNED BY public.tbl_payment.id;

CREATE TABLE public.tbl_product (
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

CREATE TABLE public.tbl_product_category (
    id integer NOT NULL,
    name character varying(255),
    status integer NOT NULL
);

CREATE SEQUENCE public.tbl_product_category_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_product_category_id_seq OWNED BY public.tbl_product_category.id;

CREATE SEQUENCE public.tbl_product_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_product_id_seq OWNED BY public.tbl_product.id;

CREATE TABLE public.tbl_product_images (
    id integer NOT NULL,
    name character varying(255),
    productfk integer NOT NULL
);

CREATE SEQUENCE public.tbl_product_images_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_product_images_id_seq OWNED BY public.tbl_product_images.id;

CREATE TABLE public.tbl_product_subcategory2 (
    id integer NOT NULL,
    icon character varying(255),
    name character varying(255),
    priority integer NOT NULL,
    productcategoryfk integer NOT NULL,
    status integer NOT NULL
);

CREATE SEQUENCE public.tbl_product_subcategory2_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_product_subcategory2_id_seq OWNED BY public.tbl_product_subcategory2.id;

CREATE TABLE public.tbl_review (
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

CREATE SEQUENCE public.tbl_review_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_review_id_seq OWNED BY public.tbl_review.id;

CREATE TABLE public.tbl_token (
    id integer NOT NULL,
    expired boolean NOT NULL,
    revoked boolean NOT NULL,
    token character varying(255),
    tokentype character varying(255),
    userid integer,
    CONSTRAINT tbl_token_tokentype_check CHECK (((tokentype)::text = 'BEARER'::text))
);

CREATE SEQUENCE public.tbl_token_seq
    START WITH 1
    INCREMENT BY 50
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

CREATE TABLE public.tbl_trusted_device (
    id integer NOT NULL,
    createdat timestamp(6) without time zone,
    expiresat timestamp(6) without time zone,
    label character varying(255),
    lastip character varying(255),
    lastusedat timestamp(6) without time zone,
    tokenhash character varying(128),
    userfk integer NOT NULL
);

CREATE SEQUENCE public.tbl_trusted_device_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.tbl_trusted_device_id_seq OWNED BY public.tbl_trusted_device.id;

CREATE TABLE public.tbl_user (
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

CREATE SEQUENCE public.tbl_user_seq
    START WITH 1
    INCREMENT BY 50
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER TABLE ONLY public.tbl_blog ALTER COLUMN id SET DEFAULT nextval('public.tbl_blog_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_classification ALTER COLUMN id SET DEFAULT nextval('public.tbl_classification_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_delivery_zone ALTER COLUMN id SET DEFAULT nextval('public.tbl_delivery_zone_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_landing_page_content ALTER COLUMN id SET DEFAULT nextval('public.tbl_landing_page_content_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_lipa_mdogo ALTER COLUMN id SET DEFAULT nextval('public.tbl_lipa_mdogo_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_order ALTER COLUMN id SET DEFAULT nextval('public.tbl_order_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_order_details ALTER COLUMN id SET DEFAULT nextval('public.tbl_order_details_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_order_log ALTER COLUMN id SET DEFAULT nextval('public.tbl_order_log_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_order_status_history ALTER COLUMN id SET DEFAULT nextval('public.tbl_order_status_history_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_paybill ALTER COLUMN id SET DEFAULT nextval('public.tbl_paybill_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_payment ALTER COLUMN id SET DEFAULT nextval('public.tbl_payment_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_payment_activity ALTER COLUMN id SET DEFAULT nextval('public.tbl_payment_activity_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_product ALTER COLUMN id SET DEFAULT nextval('public.tbl_product_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_product_category ALTER COLUMN id SET DEFAULT nextval('public.tbl_product_category_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_product_images ALTER COLUMN id SET DEFAULT nextval('public.tbl_product_images_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_product_subcategory2 ALTER COLUMN id SET DEFAULT nextval('public.tbl_product_subcategory2_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_review ALTER COLUMN id SET DEFAULT nextval('public.tbl_review_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_trusted_device ALTER COLUMN id SET DEFAULT nextval('public.tbl_trusted_device_id_seq'::regclass);

ALTER TABLE ONLY public.tbl_blog
    ADD CONSTRAINT tbl_blog_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_classification
    ADD CONSTRAINT tbl_classification_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_delivery_zone
    ADD CONSTRAINT tbl_delivery_zone_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_landing_page_content
    ADD CONSTRAINT tbl_landing_page_content_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_lipa_mdogo
    ADD CONSTRAINT tbl_lipa_mdogo_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_order_details
    ADD CONSTRAINT tbl_order_details_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_order_log
    ADD CONSTRAINT tbl_order_log_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_order
    ADD CONSTRAINT tbl_order_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_order_status_history
    ADD CONSTRAINT tbl_order_status_history_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_paybill
    ADD CONSTRAINT tbl_paybill_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_payment_activity
    ADD CONSTRAINT tbl_payment_activity_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_payment
    ADD CONSTRAINT tbl_payment_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_product_category
    ADD CONSTRAINT tbl_product_category_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_product_images
    ADD CONSTRAINT tbl_product_images_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_product
    ADD CONSTRAINT tbl_product_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_product_subcategory2
    ADD CONSTRAINT tbl_product_subcategory2_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_review
    ADD CONSTRAINT tbl_review_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_token
    ADD CONSTRAINT tbl_token_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_trusted_device
    ADD CONSTRAINT tbl_trusted_device_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_user
    ADD CONSTRAINT tbl_user_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.tbl_trusted_device
    ADD CONSTRAINT uk_8s9cygiu5o8cie5yyxi47hwpg UNIQUE (tokenhash);

ALTER TABLE ONLY public.tbl_token
    ADD CONSTRAINT uk_c5dy8rus7r6nkaicmi5cglfbt UNIQUE (token);

ALTER TABLE ONLY public.tbl_delivery_zone
    ADD CONSTRAINT uk_nuxqebpiw5cqe2qucc6udb3h8 UNIQUE (code);

ALTER TABLE ONLY public.tbl_order_details
    ADD CONSTRAINT fk6a6ed580y7vxiif4bss8fohvs FOREIGN KEY (productfk) REFERENCES public.tbl_product(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.tbl_product_images
    ADD CONSTRAINT fk7o1bm3ealwxn0nev9shm0q512 FOREIGN KEY (productfk) REFERENCES public.tbl_product(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.tbl_payment
    ADD CONSTRAINT fk7o25u0cpgwuc9q2y9pd3efo16 FOREIGN KEY (orderfk) REFERENCES public.tbl_order(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.tbl_payment_activity
    ADD CONSTRAINT fk83vbyrhcp37q7gme43han9qi1 FOREIGN KEY (userfk) REFERENCES public.tbl_user(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.tbl_product_subcategory2
    ADD CONSTRAINT fkb6qcegduqp5ld27aykpi4jd8t FOREIGN KEY (productcategoryfk) REFERENCES public.tbl_product_category(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.tbl_payment_activity
    ADD CONSTRAINT fkf5b3qjgp6djx3xtv0ja8m2g7g FOREIGN KEY (orderfk) REFERENCES public.tbl_order(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.tbl_payment
    ADD CONSTRAINT fknm81c4gyqbyv2nw7q1lo35wx2 FOREIGN KEY (userfk) REFERENCES public.tbl_user(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.tbl_order_details
    ADD CONSTRAINT fko7ek2cjli5xf36bfa6l2d0eag FOREIGN KEY (orderfk) REFERENCES public.tbl_order(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.tbl_token
    ADD CONSTRAINT fkot4amfbl3vvt0phhpydgux8gg FOREIGN KEY (userid) REFERENCES public.tbl_user(id);

ALTER TABLE ONLY public.tbl_product
    ADD CONSTRAINT fkpajapi3co2af1fiwqcxxue5n3 FOREIGN KEY (classificationfk) REFERENCES public.tbl_classification(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.tbl_order
    ADD CONSTRAINT fktmj2t9xwdy9b7c3cbfnqayy46 FOREIGN KEY (userfk) REFERENCES public.tbl_user(id) ON DELETE CASCADE;
