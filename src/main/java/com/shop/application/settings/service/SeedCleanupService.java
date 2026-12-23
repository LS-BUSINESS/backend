package com.shop.application.settings.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Removes sample data inserted by 000010_seed_data.up.sql so a shop can start fresh
 * without wiping the admin account, MOP settings, or any custom products/categories.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SeedCleanupService {

    private static final List<String> SEED_BANNERS = List.of(
            "/banners/retail-1.svg",
            "/banners/retail-2.svg",
            "/banners/wholesale-1.svg");

    private static final List<String> SEED_PRODUCTS = List.of(
            "Advanced Snail 96 Mucin Power Essence 100ml",
            "Relief Sun: Rice + Probiotics SPF50+ PA++++ 50ml",
            "Heartleaf 77% Soothing Toner 250ml",
            "1025 Dokdo Cleanser 150ml",
            "Water Sleeping Mask 70ml",
            "Green Tea Seed Serum 80ml",
            "AHA BHA PHA 30 Days Miracle Toner 150ml",
            "Hyaluronic Acid Watery Sun Gel SPF50+ PA++++ 50ml",
            "DIVE-IN Low Molecular Hyaluronic Acid Serum 50ml",
            "Ceramide Ato Concentrate Cream 200ml",
            "Tea Tree Care Solution Essential Mask (10 sheets)",
            "Juicy Lasting Tint 5.5g");

    private static final List<String> SEED_CATEGORIES = List.of(
            "cleansers",
            "toners",
            "serums-essences",
            "moisturizers",
            "sunscreen",
            "masks",
            "makeup");

    public record Result(int bannersDeleted, int productsDeleted, int categoriesDeleted) {
    }

    public record RestoreResult(int bannersRestored, int productsRestored, int categoriesRestored) {
    }

    private final JdbcTemplate jdbc;

    public boolean hasSeedData() {
        Integer banners = jdbc.queryForObject(
                "SELECT COUNT(*) FROM banners WHERE image_url IN (" + placeholders(SEED_BANNERS.size()) + ")",
                Integer.class, SEED_BANNERS.toArray());
        if (banners != null && banners > 0)
            return true;
        Integer products = jdbc.queryForObject(
                "SELECT COUNT(*) FROM products WHERE name IN (" + placeholders(SEED_PRODUCTS.size()) + ")",
                Integer.class, SEED_PRODUCTS.toArray());
        if (products != null && products > 0)
            return true;
        Integer categories = jdbc.queryForObject(
                "SELECT COUNT(*) FROM categories c WHERE c.slug IN (" + placeholders(SEED_CATEGORIES.size()) + ")"
                        + " AND NOT EXISTS (SELECT 1 FROM products p WHERE p.category_id = c.id)",
                Integer.class, SEED_CATEGORIES.toArray());
        return categories != null && categories > 0;
    }

    @Transactional
    public Result removeSeedData(String actor) {
        int banners = jdbc.update(
                "DELETE FROM banners WHERE image_url IN (" + placeholders(SEED_BANNERS.size()) + ")",
                SEED_BANNERS.toArray());
        int products = jdbc.update(
                "DELETE FROM products WHERE name IN (" + placeholders(SEED_PRODUCTS.size()) + ")",
                SEED_PRODUCTS.toArray());
        int categories = jdbc.update(
                "DELETE FROM categories c WHERE c.slug IN (" + placeholders(SEED_CATEGORIES.size()) + ")"
                        + " AND NOT EXISTS (SELECT 1 FROM products p WHERE p.category_id = c.id)",
                SEED_CATEGORIES.toArray());
        log.info("Admin {} removed seed data: {} banners, {} products, {} categories",
                actor, banners, products, categories);
        return new Result(banners, products, categories);
    }

    /**
     * Restores the demo categories, 12 sample products (with wholesale price tiers), and 3 banners.
     * Idempotent: skips any item that already exists and never touches custom products, orders, or settings.
     */
    @Transactional
    public RestoreResult restoreSeedData(String actor) {
        int categories = jdbc.update("""
                INSERT INTO categories (name, slug, sort_order) VALUES
                    ('Cleansers',          'cleansers',       1),
                    ('Toners',             'toners',          2),
                    ('Serums & Essences',  'serums-essences', 3),
                    ('Moisturizers',       'moisturizers',    4),
                    ('Sunscreen',          'sunscreen',       5),
                    ('Masks',              'masks',           6),
                    ('Makeup',             'makeup',          7)
                ON CONFLICT (slug) DO NOTHING
                """);

        int products = jdbc.update("""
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
                     'Hydrating serum with green tea extract and seed oil for a strong moisture barrier.',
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
                JOIN categories c ON c.slug = v.category_slug
                WHERE NOT EXISTS (SELECT 1 FROM products existing WHERE existing.name = v.name)
                """);

        jdbc.update("""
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
                JOIN products p ON p.name = t.product_name
                WHERE NOT EXISTS (
                    SELECT 1 FROM price_tiers existing
                    WHERE existing.product_id = p.id AND existing.min_boxes = t.min_boxes
                )
                """);

        int banners = jdbc.update("""
                INSERT INTO banners (image_url, title, subtitle, link_url, mode, sort_order, active)
                SELECT v.image_url, v.title, v.subtitle, v.link_url, v.mode, v.sort_order, v.active
                FROM (VALUES
                    ('/banners/retail-1.svg',    'Glow Every Day',            'Authentic local skincare, delivered to your routine', '/products',                    'RETAIL',    1, TRUE),
                    ('/banners/retail-2.svg',    'Sun care season',           'SPF50+ favourites on sale this month',                '/products?category=sunscreen', 'RETAIL',    2, TRUE),
                    ('/banners/wholesale-1.svg', 'Become a supplier partner', 'Box prices, tier discounts and fast restock',         '/products',                    'WHOLESALE', 1, TRUE)
                ) AS v(image_url, title, subtitle, link_url, mode, sort_order, active)
                WHERE NOT EXISTS (SELECT 1 FROM banners existing WHERE existing.image_url = v.image_url)
                """);

        log.info("Admin {} restored seed data: {} banners, {} products, {} categories",
                actor, banners, products, categories);
        return new RestoreResult(banners, products, categories);
    }

    private static String placeholders(int count) {
        return String.join(", ", java.util.Collections.nCopies(count, "?"));
    }
}
