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

    private static String placeholders(int count) {
        return String.join(", ", java.util.Collections.nCopies(count, "?"));
    }
}
