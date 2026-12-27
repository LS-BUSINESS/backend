ALTER TABLE product_variants
    ADD COLUMN IF NOT EXISTS size VARCHAR(60);

ALTER TABLE product_variants
    DROP CONSTRAINT IF EXISTS uq_product_variants_product_name;

CREATE UNIQUE INDEX IF NOT EXISTS uq_product_variants_product_name_size
    ON product_variants (product_id, LOWER(name), LOWER(COALESCE(size, '')));
