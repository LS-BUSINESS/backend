-- Removes everything inserted by 000010_seed_data.up.sql

DELETE FROM banners
WHERE image_url IN ('/banners/retail-1.svg', '/banners/retail-2.svg', '/banners/wholesale-1.svg');

-- price_tiers are removed by ON DELETE CASCADE
DELETE FROM products
WHERE name IN (
    'Advanced Snail 96 Mucin Power Essence 100ml',
    'Relief Sun: Rice + Probiotics SPF50+ PA++++ 50ml',
    'Heartleaf 77% Soothing Toner 250ml',
    '1025 Dokdo Cleanser 150ml',
    'Water Sleeping Mask 70ml',
    'Green Tea Seed Serum 80ml',
    'AHA BHA PHA 30 Days Miracle Toner 150ml',
    'Hyaluronic Acid Watery Sun Gel SPF50+ PA++++ 50ml',
    'DIVE-IN Low Molecular Hyaluronic Acid Serum 50ml',
    'Ceramide Ato Concentrate Cream 200ml',
    'Tea Tree Care Solution Essential Mask (10 sheets)',
    'Juicy Lasting Tint 5.5g'
);

DELETE FROM categories c
WHERE c.slug IN ('cleansers', 'toners', 'serums-essences', 'moisturizers', 'sunscreen', 'masks', 'makeup')
  AND NOT EXISTS (SELECT 1 FROM products p WHERE p.category_id = c.id);

DELETE FROM admins
WHERE email = lower(NULLIF(current_setting('app.admin_email', true), ''));

DROP EXTENSION IF EXISTS pgcrypto;
