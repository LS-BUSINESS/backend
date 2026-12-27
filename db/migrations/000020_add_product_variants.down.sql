ALTER TABLE order_items
    DROP COLUMN IF EXISTS variant_id,
    DROP COLUMN IF EXISTS variant_name;

DROP TABLE IF EXISTS product_variants;
