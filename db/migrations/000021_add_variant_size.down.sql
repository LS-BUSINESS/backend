DROP INDEX IF EXISTS uq_product_variants_product_name_size;

ALTER TABLE product_variants
    DROP COLUMN IF EXISTS size;
