-- V22: Cryptographically random, single-use password reset tokens.
--
-- Only the SHA-256 hex hash of the raw token is stored; raw tokens are emailed
-- once in the reset link and never persisted or logged.

CREATE TABLE IF NOT EXISTS public.tbl_password_reset_token (
    id          bigserial PRIMARY KEY,
    user_id     integer NOT NULL REFERENCES public.tbl_user (id) ON DELETE CASCADE,
    token_hash  character varying(64) NOT NULL UNIQUE,
    expires_at  timestamp(6) without time zone NOT NULL,
    used_at     timestamp(6) without time zone,
    created_at  timestamp(6) without time zone NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_password_reset_token_user_unused
    ON public.tbl_password_reset_token (user_id)
    WHERE used_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_password_reset_token_expires
    ON public.tbl_password_reset_token (expires_at);
