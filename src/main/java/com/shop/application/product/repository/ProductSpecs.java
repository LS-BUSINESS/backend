package com.shop.application.product.repository;

import com.shop.application.product.entity.Product;

import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** Dynamic product search filters and sorting. */
public final class ProductSpecs {

    private ProductSpecs() {
    }

    public record Filter(String search, String categorySlug, Long categoryId, String brand,
                         BigDecimal minPrice, BigDecimal maxPrice, Boolean active, Boolean featured,
                         String sort) {
    }

    public static Specification<Product> of(Filter f) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            var category = root.join("category");
            Expression<BigDecimal> price = cb.coalesce(root.get("salePrice"), root.get("retailPrice"));

            if (f.active() != null) predicates.add(cb.equal(root.get("active"), f.active()));
            if (f.featured() != null && f.featured()) predicates.add(cb.isTrue(root.get("featured")));
            if (f.categorySlug() != null && !f.categorySlug().isBlank()) {
                predicates.add(cb.equal(category.get("slug"), f.categorySlug().trim()));
            }
            if (f.categoryId() != null) predicates.add(cb.equal(category.get("id"), f.categoryId()));
            if (f.brand() != null && !f.brand().isBlank()) {
                predicates.add(cb.equal(cb.lower(root.get("brand")), f.brand().trim().toLowerCase()));
            }
            if (f.search() != null && !f.search().isBlank()) {
                String like = "%" + f.search().trim().toLowerCase()
                        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("name")), like, '\\'),
                        cb.like(cb.lower(root.get("brand")), like, '\\'),
                        cb.like(cb.lower(category.get("name")), like, '\\')));
            }
            if (f.minPrice() != null) predicates.add(cb.greaterThanOrEqualTo(price, f.minPrice()));
            if (f.maxPrice() != null) predicates.add(cb.lessThanOrEqualTo(price, f.maxPrice()));

            // Count queries must not carry an ORDER BY
            Class<?> resultType = query.getResultType();
            if (resultType != Long.class && resultType != long.class) {
                String sort = f.sort() == null ? "newest" : f.sort();
                switch (sort) {
                    case "price_asc" -> query.orderBy(cb.asc(price), cb.asc(root.get("id")));
                    case "price_desc" -> query.orderBy(cb.desc(price), cb.asc(root.get("id")));
                    case "name" -> query.orderBy(cb.asc(cb.lower(root.get("name"))), cb.asc(root.get("id")));
                    case "featured" -> query.orderBy(cb.desc(root.get("featured")), cb.desc(root.get("createdAt")),
                            cb.desc(root.get("id")));
                    default -> query.orderBy(cb.desc(root.get("createdAt")), cb.desc(root.get("id")));
                }
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
