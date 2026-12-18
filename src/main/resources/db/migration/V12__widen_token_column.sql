-- Makes room for refresh tokens.
--
-- tbl_token.token was varchar(255). That held access tokens, but V11 started
-- storing refresh tokens too, and a refresh token is longer: it carries a
-- "use":"refresh" claim, and like every JWT here it grows with the account's
-- email address. From about 38 characters of email the refresh token passed
-- 255 and the insert failed - "value too long for type character varying(255)"
-- - so that customer could not sign in at all (HTTP 500).
--
-- 2048 leaves room for an email at its 255-character limit plus any claim
-- added later, and stays well inside PostgreSQL's btree limit for the unique
-- index on this column. Widening a varchar is a catalogue-only change on
-- PostgreSQL: no table rewrite, no long lock on the sign-in path.

ALTER TABLE tbl_token ALTER COLUMN token TYPE varchar(2048);
