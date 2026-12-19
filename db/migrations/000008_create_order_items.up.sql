-- qty = pieces (RETAIL) or boxes (WHOLESALE); stock_units = pieces reserved from stock
-- product_name / units_per_box are snapshots so history survives product edits/deletes
CREATE TABLE order_items (
    id            BIGSERIAL PRIMARY KEY,
    order_id      BIGINT        NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    product_id    BIGINT        REFERENCES products (id) ON DELETE SET NULL,
    product_name  VARCHAR(200)  NOT NULL,
    units_per_box INTEGER       NOT NULL DEFAULT 1,
    qty           INTEGER       NOT NULL,
    stock_units   INTEGER       NOT NULL,
    unit_price    NUMERIC(12,2) NOT NULL,
    subtotal      NUMERIC(12,2) NOT NULL,
    CONSTRAINT ck_order_items_qty CHECK (qty > 0),
    CONSTRAINT ck_order_items_stock_units CHECK (stock_units > 0),
    CONSTRAINT ck_order_items_units_per_box CHECK (units_per_box > 0),
    CONSTRAINT ck_order_items_unit_price CHECK (unit_price >= 0),
    CONSTRAINT ck_order_items_subtotal CHECK (subtotal >= 0)
);

CREATE INDEX idx_order_items_order_id ON order_items (order_id);
CREATE INDEX idx_order_items_product_id ON order_items (product_id);
