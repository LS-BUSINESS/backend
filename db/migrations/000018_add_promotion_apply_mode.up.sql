ALTER TABLE promotion_events
    ADD COLUMN IF NOT EXISTS apply_mode VARCHAR(16) NOT NULL DEFAULT 'RETAIL';

ALTER TABLE promotion_events
    DROP CONSTRAINT IF EXISTS ck_promotion_events_apply_mode;

ALTER TABLE promotion_events
    ADD CONSTRAINT ck_promotion_events_apply_mode CHECK (apply_mode IN ('RETAIL', 'WHOLESALE', 'BOTH'));
