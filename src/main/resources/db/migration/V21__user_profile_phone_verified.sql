-- V21: Track phone verification state and optional default delivery address on tbl_user.
--
-- Google Sign-In provisions accounts with phone = NULL (never a placeholder number).
-- V8 already makes ux_user_phone a partial unique index ignoring NULL/blank values,
-- so multiple Google accounts without a phone number can coexist cleanly until each
-- customer adds their own Kenyan mobile number.
--
-- Manual phone entry without SMS OTP verification leaves phone_verified = false.

ALTER TABLE public.tbl_user
    ADD COLUMN IF NOT EXISTS phone_verified boolean NOT NULL DEFAULT false;

ALTER TABLE public.tbl_user
    ADD COLUMN IF NOT EXISTS default_delivery_address character varying(255);
