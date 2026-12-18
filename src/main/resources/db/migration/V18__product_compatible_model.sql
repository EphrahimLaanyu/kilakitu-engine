-- V18: add a free-text "compatible model" field to products, for repair/spare
-- parts listings ("fits iPhone 11, iPhone 11 Pro, iPhone 11 Pro Max").
--
-- Free text, comma-separated, normalized by the application layer (lowercased,
-- trimmed, split on commas) before it is used for search or faceting - not a
-- structured device picker. Additive and nullable: no rewrite, no existing row
-- touched. A product with nothing here (most non-parts products) just has no
-- compatible-model facet value and is unaffected by any of this.

ALTER TABLE public.tbl_product ADD COLUMN IF NOT EXISTS compatible_model character varying(500);
