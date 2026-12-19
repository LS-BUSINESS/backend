-- stock is counted in single pieces (units); a wholesale box uses units_per_box pieces
-- moq = minimum order quantity in BOXES for wholesale
CREATE TABLE products (
    id            BIGSERIAL PRIMARY KEY,
    category_id   BIGINT        NOT NULL REFERENCES categories (id) ON DELETE RESTRICT,
    name          VARCHAR(200)  NOT NULL,
    brand         VARCHAR(100)  NOT NULL,
    description   TEXT,
    how_to_use    TEXT,
    images        JSONB         NOT NULL DEFAULT '[]'::jsonb,
    retail_price  NUMERIC(12,2) NOT NULL,
    sale_price    NUMERIC(12,2),
    units_per_box INTEGER       NOT NULL DEFAULT 1,
    moq           INTEGER       NOT NULL DEFAULT 1,
    stock         INTEGER       NOT NULL DEFAULT 0,
    featured      BOOLEAN       NOT NULL DEFAULT FALSE,
    active        BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_products_retail_price CHECK (retail_price >= 0),
    CONSTRAINT ck_products_sale_price CHECK (sale_price IS NULL OR (sale_price >= 0 AND sale_price <= retail_price)),
    CONSTRAINT ck_products_units_per_box CHECK (units_per_box > 0),
    CONSTRAINT ck_products_moq CHECK (moq > 0),
    CONSTRAINT ck_products_stock CHECK (stock >= 0),
    CONSTRAINT ck_products_images_array CHECK (jsonb_typeof(images) = 'array')
);

CREATE INDEX idx_products_category_id ON products (category_id);
CREATE INDEX idx_products_active_created ON products (active, created_at DESC);
CREATE INDEX idx_products_brand ON products (brand);
