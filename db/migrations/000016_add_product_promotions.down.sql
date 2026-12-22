ALTER TABLE products
    DROP COLUMN IF EXISTS promo_ends_at,
    DROP COLUMN IF EXISTS promo_starts_at,
    DROP COLUMN IF EXISTS promo_event,
    DROP COLUMN IF EXISTS discount_value,
    DROP COLUMN IF EXISTS discount_type;
