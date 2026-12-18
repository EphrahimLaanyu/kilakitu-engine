-- V3: indexes for the lookups the repositories actually run.
--
-- The baseline has primary keys and nothing else, so every lookup not by id
-- reads the whole table: tracking an order, matching an M-Pesa callback,
-- loading an order's line items. Invisible at a thousand rows, the entire
-- problem at a hundred thousand. Each index below names the query it serves.
--
-- Spring Data's ...IgnoreCase compares upper(column) = upper(?), so those
-- lookups get expression indexes on upper(column).

-- tbl_order ------------------------------------------------------------------
CREATE INDEX IF NOT EXISTS idx_order_userfk            ON tbl_order (userfk, id DESC);          -- findAllByUserfk[AndStatusNot...OrderByIdDesc]
CREATE INDEX IF NOT EXISTS idx_order_status            ON tbl_order (status);                   -- findAllByStatus
CREATE INDEX IF NOT EXISTS idx_order_paybillref        ON tbl_order (paybillref);               -- findByPaybillref (C2B paybill callback)
CREATE INDEX IF NOT EXISTS idx_order_orderid_upper     ON tbl_order (upper(orderid));           -- findFirstByOrderidIgnoreCase (order tracking)
CREATE INDEX IF NOT EXISTS idx_order_fulfilment        ON tbl_order (fulfilmentstatus, id DESC);-- findAllByFulfilmentstatusOrderByIdDesc
CREATE INDEX IF NOT EXISTS idx_order_review_due        ON tbl_order (fulfilmentstatus, fulfilmentupdatedat)
    WHERE reviewrequestedat IS NULL;                                               -- daily review-request job

-- order children ---------------------------------------------------------------
CREATE INDEX IF NOT EXISTS idx_order_details_orderfk   ON tbl_order_details (orderfk);
CREATE INDEX IF NOT EXISTS idx_order_status_hist_order ON tbl_order_status_history (orderfk, id);
CREATE INDEX IF NOT EXISTS idx_payment_activity_order  ON tbl_payment_activity (orderfk);

-- tbl_payment (M-Pesa) -----------------------------------------------------------
CREATE INDEX IF NOT EXISTS idx_payment_checkout_req    ON tbl_payment (mpesaexpresscheckoutrequestid); -- STK callback, locked row lookup
CREATE INDEX IF NOT EXISTS idx_payment_merchant_req    ON tbl_payment (mpesaexpressmerchantrequestid);
CREATE INDEX IF NOT EXISTS idx_payment_orderfk         ON tbl_payment (orderfk, id DESC);       -- findTopByOrderfkOrderByIdDesc
CREATE INDEX IF NOT EXISTS idx_payment_userfk          ON tbl_payment (userfk);

-- tbl_product -----------------------------------------------------------------
CREATE INDEX IF NOT EXISTS idx_product_status          ON tbl_product (status, id DESC);        -- storefront listings
CREATE INDEX IF NOT EXISTS idx_product_classification  ON tbl_product (classificationfk, status);
CREATE INDEX IF NOT EXISTS idx_product_category        ON tbl_product (category, status, id DESC);
CREATE INDEX IF NOT EXISTS idx_product_subcategory     ON tbl_product (subcategory, status, id DESC);
CREATE INDEX IF NOT EXISTS idx_product_category_upper  ON tbl_product (upper(category), status);
CREATE INDEX IF NOT EXISTS idx_product_subcat_upper    ON tbl_product (upper(subcategory), status);
CREATE INDEX IF NOT EXISTS idx_product_name            ON tbl_product (name);                   -- findByName (duplicate check)
CREATE INDEX IF NOT EXISTS idx_product_images_product  ON tbl_product_images (productfk);
CREATE INDEX IF NOT EXISTS idx_product_images_name     ON tbl_product_images (name);

-- catalogue lookups -----------------------------------------------------------
CREATE INDEX IF NOT EXISTS idx_product_category_name   ON tbl_product_category (upper(name));
CREATE INDEX IF NOT EXISTS idx_product_subcat2_name    ON tbl_product_subcategory2 (name);
CREATE INDEX IF NOT EXISTS idx_classification_status   ON tbl_classification (status, priority);

-- reviews -----------------------------------------------------------------------
CREATE INDEX IF NOT EXISTS idx_review_product          ON tbl_review (productfk, status, createdat DESC);
CREATE INDEX IF NOT EXISTS idx_review_product_user     ON tbl_review (productfk, userfk);
CREATE INDEX IF NOT EXISTS idx_review_status           ON tbl_review (status, createdat DESC);

-- users, sessions, devices ------------------------------------------------------
CREATE INDEX IF NOT EXISTS idx_user_email              ON tbl_user (email);                     -- sign-in
CREATE INDEX IF NOT EXISTS idx_user_phone              ON tbl_user (phone);                     -- sign-in by phone, guest checkout
CREATE INDEX IF NOT EXISTS idx_user_role               ON tbl_user (role);                      -- AdminBootstrap staff count
CREATE INDEX IF NOT EXISTS idx_token_user              ON tbl_token (userid);                   -- revoke on logout / new login
CREATE INDEX IF NOT EXISTS idx_trusted_device_user     ON tbl_trusted_device (userfk, lastusedat DESC);
CREATE INDEX IF NOT EXISTS idx_trusted_device_expiry   ON tbl_trusted_device (expiresat);

-- credit ------------------------------------------------------------------------
CREATE INDEX IF NOT EXISTS idx_lipa_mdogo_phone        ON tbl_lipa_mdogo (phone);
