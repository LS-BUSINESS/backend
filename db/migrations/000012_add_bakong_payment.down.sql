DROP INDEX IF EXISTS idx_orders_khqr_md5_open;
DROP INDEX IF EXISTS uq_orders_bakong_hash;
ALTER TABLE orders
    DROP CONSTRAINT IF EXISTS ck_orders_paid_via,
    DROP COLUMN IF EXISTS payment_proof_object,
    DROP COLUMN IF EXISTS paid_alert_refs,
    DROP COLUMN IF EXISTS paid_via,
    DROP COLUMN IF EXISTS paid_from_account,
    DROP COLUMN IF EXISTS paid_amount,
    DROP COLUMN IF EXISTS bakong_hash,
    DROP COLUMN IF EXISTS khqr_md5;
