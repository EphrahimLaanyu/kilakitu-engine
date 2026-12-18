-- V5: the shopping cart moves out of Firebase and into this database.
--
-- WHY
-- The cart lived in a Firebase Realtime Database at /cart/{cartId}, and the
-- app never authenticated to Firebase - so the rules had to be open for the
-- cart to work at all. After sign-in the cart key was String(user.id), a
-- sequential integer, which made every shopper's basket readable by anyone who
-- could count. The database URL is in the published JavaScript bundle.
--
-- HOW THIS FIXES IT
-- A guest cart is reachable only by an opaque 43-character token that the
-- server generates and nothing else can guess. An account cart is reachable
-- only by presenting that account's JWT - never by a token, even the token the
-- cart was created with. Those two rules are enforced in CartServiceImpl; this
-- file only provides somewhere for them to be true.
--
-- WHAT IS DELIBERATELY NOT STORED
-- No price, no product name, no image. A cart row is a product id and a
-- quantity; everything a shopper sees is read from the catalogue at the moment
-- they look. A cart from last week therefore shows this week's price, and a
-- cart cannot be edited into a discount.

CREATE TABLE public.tbl_cart (
    id integer NOT NULL,
    -- Opaque, server-generated, 43 characters of base64url over 32 random
    -- bytes. This is a bearer credential for a guest cart, which is why it is
    -- long and why it stops working the moment the cart is claimed.
    carttoken character varying(64) NOT NULL,
    -- NULL while the shopper is a guest; set when they sign in and the cart is
    -- claimed. Once set, the token is no longer a way in.
    userfk integer,
    createdat timestamp(6) without time zone,
    updatedat timestamp(6) without time zone
);

CREATE SEQUENCE public.tbl_cart_id_seq
    AS integer START WITH 1 INCREMENT BY 1 NO MINVALUE NO MAXVALUE CACHE 1;
ALTER SEQUENCE public.tbl_cart_id_seq OWNED BY public.tbl_cart.id;
ALTER TABLE ONLY public.tbl_cart
    ALTER COLUMN id SET DEFAULT nextval('public.tbl_cart_id_seq'::regclass);
ALTER TABLE ONLY public.tbl_cart ADD CONSTRAINT tbl_cart_pkey PRIMARY KEY (id);

CREATE TABLE public.tbl_cart_item (
    id integer NOT NULL,
    cartfk integer NOT NULL,
    productfk integer NOT NULL,
    quantity integer NOT NULL,
    addedat timestamp(6) without time zone
);

CREATE SEQUENCE public.tbl_cart_item_id_seq
    AS integer START WITH 1 INCREMENT BY 1 NO MINVALUE NO MAXVALUE CACHE 1;
ALTER SEQUENCE public.tbl_cart_item_id_seq OWNED BY public.tbl_cart_item.id;
ALTER TABLE ONLY public.tbl_cart_item
    ALTER COLUMN id SET DEFAULT nextval('public.tbl_cart_item_id_seq'::regclass);
ALTER TABLE ONLY public.tbl_cart_item ADD CONSTRAINT tbl_cart_item_pkey PRIMARY KEY (id);

-- The token is how a guest cart is found, so it must be unique and indexed.
CREATE UNIQUE INDEX ux_cart_carttoken ON public.tbl_cart (carttoken);

-- One cart per account. Partial, because every guest cart has a NULL userfk
-- and Postgres would otherwise treat only the first as distinct.
CREATE UNIQUE INDEX ux_cart_userfk ON public.tbl_cart (userfk) WHERE userfk IS NOT NULL;

-- A product appears at most once in a cart; adding it again changes a quantity
-- rather than adding a row. Without this, a double-tap on a slow connection
-- leaves two rows for one product and the cart shows it twice.
CREATE UNIQUE INDEX ux_cart_item_cart_product ON public.tbl_cart_item (cartfk, productfk);
CREATE INDEX ix_cart_item_cartfk ON public.tbl_cart_item (cartfk);

-- Abandoned guest carts are swept by the maintenance job; it deletes by age.
CREATE INDEX ix_cart_updatedat ON public.tbl_cart (updatedat);

ALTER TABLE ONLY public.tbl_cart_item
    ADD CONSTRAINT fk_cart_item_cart FOREIGN KEY (cartfk)
    REFERENCES public.tbl_cart(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.tbl_cart_item
    ADD CONSTRAINT fk_cart_item_product FOREIGN KEY (productfk)
    REFERENCES public.tbl_product(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.tbl_cart
    ADD CONSTRAINT fk_cart_user FOREIGN KEY (userfk)
    REFERENCES public.tbl_user(id) ON DELETE CASCADE;
