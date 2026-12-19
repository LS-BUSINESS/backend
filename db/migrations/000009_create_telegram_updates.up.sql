-- Prevents processing the same Telegram update twice (webhook retries, polling restarts)
CREATE TABLE telegram_updates (
    update_id   BIGINT PRIMARY KEY,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_telegram_updates_received ON telegram_updates (received_at);
