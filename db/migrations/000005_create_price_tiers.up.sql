-- Wholesale price per BOX for a range of boxes (max_boxes NULL = no upper limit)
CREATE TABLE price_tiers (
    id         BIGSERIAL PRIMARY KEY,
    product_id BIGINT        NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    min_boxes  INTEGER       NOT NULL,
    max_boxes  INTEGER,
    unit_price NUMERIC(12,2) NOT NULL,
    CONSTRAINT ck_price_tiers_min_boxes CHECK (min_boxes > 0),
    CONSTRAINT ck_price_tiers_max_boxes CHECK (max_boxes IS NULL OR max_boxes >= min_boxes),
    CONSTRAINT ck_price_tiers_unit_price CHECK (unit_price >= 0),
    CONSTRAINT uq_price_tiers_product_min UNIQUE (product_id, min_boxes)
);

CREATE INDEX idx_price_tiers_product_id ON price_tiers (product_id);
