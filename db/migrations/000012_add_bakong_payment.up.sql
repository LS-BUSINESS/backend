-- Automatic payment detection with the Bakong Open API (check_transaction_by_md5)
ALTER TABLE orders
    ADD COLUMN khqr_md5             VARCHAR(32),
    ADD COLUMN bakong_hash          VARCHAR(128),
    ADD COLUMN paid_amount          NUMERIC(12,2),
    ADD COLUMN paid_from_account    VARCHAR(100),
    ADD COLUMN paid_via             VARCHAR(16),
    -- "chatId:messageId" pairs of the paid-order alert in the admin channel (Mark delivered)
    ADD COLUMN paid_alert_refs      TEXT,
    -- payment screenshot copied from Telegram into object storage
    ADD COLUMN payment_proof_object VARCHAR(255),
    ADD CONSTRAINT ck_orders_paid_via CHECK (paid_via IS NULL OR paid_via IN ('MANUAL', 'BAKONG'));

CREATE UNIQUE INDEX uq_orders_bakong_hash ON orders (bakong_hash) WHERE bakong_hash IS NOT NULL;
CREATE INDEX idx_orders_khqr_md5_open ON orders (status, expires_at)
    WHERE khqr_md5 IS NOT NULL AND bakong_hash IS NULL;
