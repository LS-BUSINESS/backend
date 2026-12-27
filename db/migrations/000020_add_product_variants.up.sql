CREATE TABLE IF NOT EXISTS product_variants (
    id           BIGSERIAL PRIMARY KEY,
    product_id   BIGINT NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    name         VARCHAR(120) NOT NULL,
    retail_price NUMERIC(12, 2),
    stock        INTEGER NOT NULL DEFAULT 0 CHECK (stock >= 0),
    sort_order   INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT uq_product_variants_product_name UNIQUE (product_id, name)
);

CREATE INDEX IF NOT EXISTS idx_product_variants_product_id ON product_variants(product_id);

ALTER TABLE order_items
    ADD COLUMN IF NOT EXISTS variant_id BIGINT,
    ADD COLUMN IF NOT EXISTS variant_name VARCHAR(120);
