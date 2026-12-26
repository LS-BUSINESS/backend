ALTER TABLE promotion_events
    DROP CONSTRAINT IF EXISTS ck_promotion_events_apply_mode;

ALTER TABLE promotion_events
    DROP COLUMN IF EXISTS apply_mode;
