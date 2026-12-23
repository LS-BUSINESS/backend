-- Seed data: admin account, categories, 12 sample Korean skincare products with wholesale tiers, banners.
--
-- The admin credentials come from the environment. The migrate container (backend/db/entrypoint.sh)
-- passes ADMIN_EMAIL / ADMIN_PASSWORD / ADMIN_PIN as session settings (PGOPTIONS -> app.admin_*),
-- and they are hashed here with BCrypt (pgcrypto, "$2a$" format = compatible with Spring Security).
-- If the settings are not present, no admin is inserted here and the backend creates it on startup
-- from the same environment variables (AdminBootstrap).

CREATE EXTENSION IF NOT EXISTS pgcrypto;

INSERT INTO admins (email, name, password_hash, pin_hash)
SELECT lower(current_setting('app.admin_email', true)),
       'Owner',
       crypt(current_setting('app.admin_password', true), gen_salt('bf', 10)),
       crypt(current_setting('app.admin_pin', true), gen_salt('bf', 10))
WHERE NULLIF(current_setting('app.admin_email', true), '') IS NOT NULL
  AND NULLIF(current_setting('app.admin_password', true), '') IS NOT NULL
  AND current_setting('app.admin_pin', true) ~ '^[0-9]{4}$'
ON CONFLICT (email) DO NOTHING;

INSERT INTO categories (name, slug, sort_order) VALUES
    ('Cleansers',          'cleansers',       1),
    ('Toners',             'toners',          2),
    ('Serums & Essences',  'serums-essences', 3),
    ('Moisturizers',       'moisturizers',    4),
    ('Sunscreen',          'sunscreen',       5),
    ('Masks',              'masks',           6),
    ('Makeup',             'makeup',          7)
ON CONFLICT (slug) DO NOTHING;

INSERT INTO products (category_id, name, brand, description, how_to_use, images,
                      retail_price, sale_price, units_per_box, moq, stock, featured)
SELECT c.id, v.name, v.brand, v.description, v.how_to_use,
       '["/demo-products/bottle-front.svg","/demo-products/bottle-texture.svg","/demo-products/bottle-routine.svg","/demo-products/bottle-box.svg"]'::jsonb,
       v.retail_price::numeric(12,2), v.sale_price::numeric(12,2),
       v.units_per_box, v.moq, v.stock, v.featured
FROM (VALUES
    ('serums-essences', 'Advanced Snail 96 Mucin Power Essence 100ml', 'COSRX',
     'Lightweight essence with 96% snail secretion filtrate. Repairs, hydrates and calms dull or damaged skin.',
     'After toner, apply 2-3 pumps to face and pat gently until absorbed. Use morning and night.',
     18.00, 15.90, 24, 2, 480, TRUE),
    ('sunscreen', 'Relief Sun: Rice + Probiotics SPF50+ PA++++ 50ml', 'Beauty of Joseon',
     'Creamy organic sunscreen with rice extract and grain-fermented probiotics. No white cast, comfortable daily wear.',
     'Apply generously as the last step of your morning routine. Reapply every 2-3 hours outdoors.',
     16.00, 13.50, 30, 2, 600, TRUE),
    ('toners', 'Heartleaf 77% Soothing Toner 250ml', 'ANUA',
     'Mild toner with 77% heartleaf extract that soothes redness and balances oily, sensitive skin.',
     'After cleansing, apply with a cotton pad or pat into skin with hands.',
     22.00, 19.50, 20, 1, 300, TRUE),
    ('cleansers', '1025 Dokdo Cleanser 150ml', 'Round Lab',
     'Gentle low-pH foam cleanser with deep sea water minerals. Cleans without tightness.',
     'Lather a small amount with water, massage onto damp face, rinse with lukewarm water.',
     14.00, NULL, 30, 2, 450, FALSE),
    ('masks', 'Water Sleeping Mask 70ml', 'Laneige',
     'Overnight gel mask that deeply hydrates and revitalises tired skin while you sleep.',
     'As the last step of your night routine, spread an even layer over the face. Rinse in the morning.',
     26.00, 22.00, 20, 1, 200, TRUE),
    ('serums-essences', 'Green Tea Seed Serum 80ml', 'Innisfree',
     'Hydrating serum with Jeju green tea and green tea seed oil for a strong moisture barrier.',
     'After toner, apply 2 pumps and gently press into skin.',
     28.00, 24.90, 20, 1, 240, FALSE),
    ('toners', 'AHA BHA PHA 30 Days Miracle Toner 150ml', 'Some By Mi',
     'Exfoliating toner with AHA, BHA, PHA and tea tree to clear pores and smooth texture.',
     'After cleansing, sweep over face with a cotton pad. Start with once a day.',
     15.00, 12.90, 30, 2, 360, FALSE),
    ('sunscreen', 'Hyaluronic Acid Watery Sun Gel SPF50+ PA++++ 50ml', 'Isntree',
     'Watery gel sunscreen with 8 types of hyaluronic acid. Light, fresh, no white cast.',
     'Apply evenly as the last skincare step before sun exposure. Reapply as needed.',
     17.00, NULL, 30, 2, 300, FALSE),
    ('serums-essences', 'DIVE-IN Low Molecular Hyaluronic Acid Serum 50ml', 'Torriden',
     'Five types of low-molecular hyaluronic acid for deep, long-lasting hydration.',
     'Apply 3-4 drops after toner and pat until absorbed.',
     19.00, 16.50, 24, 1, 288, TRUE),
    ('moisturizers', 'Ceramide Ato Concentrate Cream 200ml', 'Illiyoon',
     'Rich ceramide cream for dry and sensitive skin. Strengthens the skin barrier for 24 hours.',
     'Apply to face and body after showering or as the last step of skincare.',
     21.00, 18.90, 20, 1, 200, FALSE),
    ('masks', 'Tea Tree Care Solution Essential Mask (10 sheets)', 'Mediheal',
     'Sheet masks with tea tree to calm troubled skin and control excess sebum.',
     'After toner, place the sheet on the face for 15-20 minutes. Pat in the remaining essence.',
     12.00, 9.90, 40, 2, 800, FALSE),
    ('makeup', 'Juicy Lasting Tint 5.5g', 'rom&nd',
     'Glossy, juicy lip tint with long-lasting vivid colour and a non-sticky finish.',
     'Apply to the centre of the lips and blend outward. Layer for a bolder look.',
     11.00, 9.50, 50, 2, 1000, TRUE)
) AS v(category_slug, name, brand, description, how_to_use,
       retail_price, sale_price, units_per_box, moq, stock, featured)
JOIN categories c ON c.slug = v.category_slug;

-- Wholesale tiers: price per BOX
INSERT INTO price_tiers (product_id, min_boxes, max_boxes, unit_price)
SELECT p.id, t.min_boxes, t.max_boxes, t.unit_price::numeric(12,2)
FROM (VALUES
    ('Advanced Snail 96 Mucin Power Essence 100ml',        1, 4,             288.00),
    ('Advanced Snail 96 Mucin Power Essence 100ml',        5, 9,             276.00),
    ('Advanced Snail 96 Mucin Power Essence 100ml',        10, NULL::int,    264.00),
    ('Relief Sun: Rice + Probiotics SPF50+ PA++++ 50ml',   1, 4,             300.00),
    ('Relief Sun: Rice + Probiotics SPF50+ PA++++ 50ml',   5, 9,             285.00),
    ('Relief Sun: Rice + Probiotics SPF50+ PA++++ 50ml',   10, NULL,         270.00),
    ('Heartleaf 77% Soothing Toner 250ml',                 1, 4,             320.00),
    ('Heartleaf 77% Soothing Toner 250ml',                 5, 9,             305.00),
    ('Heartleaf 77% Soothing Toner 250ml',                 10, NULL,         290.00),
    ('1025 Dokdo Cleanser 150ml',                          1, 4,             270.00),
    ('1025 Dokdo Cleanser 150ml',                          5, 9,             255.00),
    ('1025 Dokdo Cleanser 150ml',                          10, NULL,         240.00),
    ('Water Sleeping Mask 70ml',                           1, 4,             380.00),
    ('Water Sleeping Mask 70ml',                           5, 9,             360.00),
    ('Water Sleeping Mask 70ml',                           10, NULL,         340.00),
    ('Green Tea Seed Serum 80ml',                          1, 4,             420.00),
    ('Green Tea Seed Serum 80ml',                          5, 9,             400.00),
    ('Green Tea Seed Serum 80ml',                          10, NULL,         380.00),
    ('AHA BHA PHA 30 Days Miracle Toner 150ml',            1, 4,             285.00),
    ('AHA BHA PHA 30 Days Miracle Toner 150ml',            5, 9,             270.00),
    ('AHA BHA PHA 30 Days Miracle Toner 150ml',            10, NULL,         255.00),
    ('Hyaluronic Acid Watery Sun Gel SPF50+ PA++++ 50ml',  1, 4,             330.00),
    ('Hyaluronic Acid Watery Sun Gel SPF50+ PA++++ 50ml',  5, 9,             315.00),
    ('Hyaluronic Acid Watery Sun Gel SPF50+ PA++++ 50ml',  10, NULL,         300.00),
    ('DIVE-IN Low Molecular Hyaluronic Acid Serum 50ml',   1, 4,             300.00),
    ('DIVE-IN Low Molecular Hyaluronic Acid Serum 50ml',   5, 9,             288.00),
    ('DIVE-IN Low Molecular Hyaluronic Acid Serum 50ml',   10, NULL,         276.00),
    ('Ceramide Ato Concentrate Cream 200ml',               1, 4,             300.00),
    ('Ceramide Ato Concentrate Cream 200ml',               5, 9,             285.00),
    ('Ceramide Ato Concentrate Cream 200ml',               10, NULL,         270.00),
    ('Tea Tree Care Solution Essential Mask (10 sheets)',  1, 4,             300.00),
    ('Tea Tree Care Solution Essential Mask (10 sheets)',  5, 9,             280.00),
    ('Tea Tree Care Solution Essential Mask (10 sheets)',  10, NULL,         260.00),
    ('Juicy Lasting Tint 5.5g',                            1, 4,             375.00),
    ('Juicy Lasting Tint 5.5g',                            5, 9,             350.00),
    ('Juicy Lasting Tint 5.5g',                            10, NULL,         325.00)
) AS t(product_name, min_boxes, max_boxes, unit_price)
JOIN products p ON p.name = t.product_name;

-- Banner images are static files served by the frontend (frontend/public/banners)
INSERT INTO banners (image_url, title, subtitle, link_url, mode, sort_order, active) VALUES
    ('/banners/retail-1.svg',    'Glow like Seoul',          'Authentic Korean skincare, delivered to your routine', '/products', 'RETAIL',    1, TRUE),
    ('/banners/retail-2.svg',    'Sun care season',          'SPF50+ favourites on sale this month',                  '/products?category=sunscreen', 'RETAIL', 2, TRUE),
    ('/banners/wholesale-1.svg', 'Become a supplier partner', 'Box prices, tier discounts and fast restock',          '/products', 'WHOLESALE', 1, TRUE);
