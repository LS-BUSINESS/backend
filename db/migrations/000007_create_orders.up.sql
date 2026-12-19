CREATE TABLE orders (
    id                     BIGSERIAL PRIMARY KEY,
    order_number           VARCHAR(32)   NOT NULL,
    access_token           VARCHAR(64)   NOT NULL,
    mode                   VARCHAR(16)   NOT NULL,
    customer_name          VARCHAR(100)  NOT NULL,
    phone                  VARCHAR(32)   NOT NULL,
    note                   VARCHAR(500),
    status                 VARCHAR(24)   NOT NULL DEFAULT 'PENDING',
    subtotal               NUMERIC(12,2) NOT NULL,
    discount               NUMERIC(12,2) NOT NULL DEFAULT 0,
    total                  NUMERIC(12,2) NOT NULL,
    khqr_string            TEXT,
    expires_at             TIMESTAMPTZ   NOT NULL,
    telegram_start_token   VARCHAR(64)   NOT NULL,
    telegram_chat_id       BIGINT,
    telegram_username      VARCHAR(64),
    client_message_id      BIGINT,
    payment_proof_file_id  VARCHAR(255),
    -- "chatId:messageId" pairs (comma separated) of the alert sent to each owner chat
    owner_alert_message_id TEXT,
    reminder_sent_at       TIMESTAMPTZ,
    paid_marked_at         TIMESTAMPTZ,
    confirmed_at           TIMESTAMPTZ,
    confirmed_by           VARCHAR(150),
    reject_count           INTEGER       NOT NULL DEFAULT 0,
    cancelled_at           TIMESTAMPTZ,
    created_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    completed_at           TIMESTAMPTZ,
    CONSTRAINT uq_orders_order_number UNIQUE (order_number),
    CONSTRAINT uq_orders_access_token UNIQUE (access_token),
    CONSTRAINT uq_orders_telegram_start_token UNIQUE (telegram_start_token),
    CONSTRAINT ck_orders_mode CHECK (mode IN ('RETAIL', 'WHOLESALE')),
    CONSTRAINT ck_orders_status CHECK (status IN
        ('PENDING', 'PAYMENT_SUBMITTED', 'SUCCESS', 'COMPLETED', 'ABANDONED', 'CANCELLED')),
    CONSTRAINT ck_orders_subtotal CHECK (subtotal >= 0),
    CONSTRAINT ck_orders_discount CHECK (discount >= 0),
    CONSTRAINT ck_orders_total CHECK (total >= 0),
    CONSTRAINT ck_orders_reject_count CHECK (reject_count >= 0),
    CONSTRAINT ck_orders_start_token CHECK (telegram_start_token ~ '^[A-Za-z0-9_-]{1,64}$')
);

CREATE INDEX idx_orders_status_created ON orders (status, created_at);
CREATE INDEX idx_orders_status_expires ON orders (status, expires_at);
CREATE INDEX idx_orders_created ON orders (created_at DESC);
CREATE INDEX idx_orders_telegram_chat ON orders (telegram_chat_id, created_at DESC);
