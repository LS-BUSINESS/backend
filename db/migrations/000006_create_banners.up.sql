-- mode: RETAIL, WHOLESALE or ALL (shown in both modes)
CREATE TABLE banners (
    id         BIGSERIAL PRIMARY KEY,
    image_url  VARCHAR(500) NOT NULL,
    title      VARCHAR(200),
    subtitle   VARCHAR(300),
    link_url   VARCHAR(500),
    mode       VARCHAR(16)  NOT NULL DEFAULT 'ALL',
    sort_order INTEGER      NOT NULL DEFAULT 0,
    active     BOOLEAN      NOT NULL DEFAULT TRUE,
    starts_at  TIMESTAMPTZ,
    ends_at    TIMESTAMPTZ,
    CONSTRAINT ck_banners_mode CHECK (mode IN ('RETAIL', 'WHOLESALE', 'ALL')),
    CONSTRAINT ck_banners_dates CHECK (starts_at IS NULL OR ends_at IS NULL OR ends_at > starts_at)
);

CREATE INDEX idx_banners_active_mode ON banners (active, mode, sort_order);
