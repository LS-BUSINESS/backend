package com.shop.application.product.service;

import com.shop.application.product.entity.PriceTier;
import com.shop.application.product.entity.Product;
import com.shop.application.product.entity.ProductVariant;
import com.shop.application.product.repository.ProductRepository;
import com.shop.application.product.repository.ProductSpecs;

import com.shop.application.category.entity.Category;
import com.shop.application.category.repository.CategoryRepository;
import com.shop.common.ApiException;
import com.shop.common.PageResponse;
import com.shop.application.product.dto.ProductDtos.BulkResult;
import com.shop.application.product.dto.ProductDtos.BulkWholesaleTiersRequest;
import com.shop.application.product.dto.ProductDtos.ClearPromotionRequest;
import com.shop.application.product.dto.ProductDtos.ProductDto;
import com.shop.application.product.dto.ProductDtos.ProductInput;
import com.shop.application.product.dto.ProductDtos.PromotionRequest;
import com.shop.application.product.dto.ProductDtos.RowResult;
import com.shop.application.product.dto.ProductDtos.TierInput;
import com.shop.application.product.dto.ProductDtos.VariantInput;
import com.shop.application.product.dto.ProductDtos.WholesaleTierRule;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class ProductService {

    public static final int MAX_BULK_ROWS = 500;

    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final Validator validator;

    // ------------------------------------------------------------------ public

    @Transactional(readOnly = true)
    public PageResponse<ProductDto> search(ProductSpecs.Filter filter, int page, int size) {
        var pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200));
        return PageResponse.of(productRepository.findAll(ProductSpecs.of(filter), pageable), ProductDto::of);
    }

    @Transactional(readOnly = true)
    public ProductDto getPublic(long id) {
        Product p = productRepository.findById(id).filter(Product::isActive)
                .orElseThrow(() -> ApiException.notFound("Product"));
        return ProductDto.of(p);
    }

    @Transactional(readOnly = true)
    public List<String> brands() {
        return productRepository.findActiveBrands();
    }

    // ------------------------------------------------------------------ admin

    @Transactional(readOnly = true)
    public ProductDto get(long id) {
        return ProductDto.of(productRepository.findById(id).orElseThrow(() -> ApiException.notFound("Product")));
    }

    @Transactional
    public ProductDto create(ProductInput in) {
        List<String> errors = validate(in, new HashMap<>());
        if (!errors.isEmpty()) throw invalid(errors);
        Product p = new Product();
        apply(p, in, resolveCategory(in, new HashMap<>()).orElseThrow());
        return ProductDto.of(productRepository.saveAndFlush(p));
    }

    @Transactional
    public ProductDto update(long id, ProductInput in) {
        Product p = productRepository.findById(id).orElseThrow(() -> ApiException.notFound("Product"));
        List<String> errors = validate(in, new HashMap<>());
        if (!errors.isEmpty()) throw invalid(errors);
        apply(p, in, resolveCategory(in, new HashMap<>()).orElseThrow());
        productRepository.flush();
        return ProductDto.of(p);
    }

    @Transactional
    public ProductDto setActive(long id, boolean active) {
        Product p = productRepository.findById(id).orElseThrow(() -> ApiException.notFound("Product"));
        p.setActive(active);
        return ProductDto.of(p);
    }

    /**
     * Applies a scheduled discount/promotion (percentage or fixed sale price) to one or many products.
     */
    @Transactional
    public List<ProductDto> applyPromotion(PromotionRequest req) {
        String type = req.discountType() == null ? "" : req.discountType().trim().toUpperCase();
        if (!"PERCENT".equals(type) && !"PRICE".equals(type)) {
            throw ApiException.badRequest("INVALID_DISCOUNT_TYPE", "discountType must be PERCENT or PRICE");
        }
        if ("PERCENT".equals(type) && (req.discountValue().compareTo(BigDecimal.ZERO) <= 0
                || req.discountValue().compareTo(new BigDecimal("99.99")) > 0)) {
            throw ApiException.badRequest("INVALID_DISCOUNT", "Percentage discount must be between 0.01 and 99.99");
        }
        if (req.promoStartsAt() != null && req.promoEndsAt() != null
                && !req.promoEndsAt().isAfter(req.promoStartsAt())) {
            throw ApiException.badRequest("INVALID_SCHEDULE", "End date must be after start date");
        }
        List<Product> products = productRepository.findAllById(req.productIds());
        if (products.isEmpty()) {
            throw ApiException.notFound("Products");
        }
        String event = blankToNull(req.promoEvent());
        for (Product p : products) {
            BigDecimal computedSale;
            if ("PERCENT".equals(type)) {
                BigDecimal factor = BigDecimal.ONE.subtract(
                        req.discountValue().divide(new BigDecimal("100"), 6, RoundingMode.HALF_UP));
                computedSale = money(p.getRetailPrice().multiply(factor));
            } else {
                computedSale = money(req.discountValue());
                if (computedSale.compareTo(p.getRetailPrice()) >= 0) {
                    throw ApiException.badRequest("INVALID_SALE_PRICE",
                            "Sale price ($" + computedSale + ") must be lower than retail price ($"
                                    + p.getRetailPrice() + ") for " + p.getName());
                }
            }
            p.setDiscountType(type);
            p.setDiscountValue(money(req.discountValue()));
            p.setSalePrice(computedSale);
            p.setPromoEvent(event);
            p.setPromoStartsAt(req.promoStartsAt());
            p.setPromoEndsAt(req.promoEndsAt());
        }
        productRepository.flush();
        return products.stream().map(ProductDto::of).toList();
    }

    /** Clears discount/promotion from one or many products. */
    @Transactional
    public List<ProductDto> clearPromotions(ClearPromotionRequest req) {
        List<Product> products = productRepository.findAllById(req.productIds());
        for (Product p : products) {
            p.setSalePrice(null);
            p.setDiscountType(null);
            p.setDiscountValue(null);
            p.setPromoEvent(null);
            p.setPromoStartsAt(null);
            p.setPromoEndsAt(null);
        }
        productRepository.flush();
        return products.stream().map(ProductDto::of).toList();
    }

    /** Applies custom wholesale box ranges + % discount or fixed box price to one or multiple products. */
    @Transactional
    public List<ProductDto> applyWholesaleTiers(BulkWholesaleTiersRequest req) {
        List<WholesaleTierRule> sortedRules = req.tiers().stream()
                .sorted(Comparator.comparingInt(WholesaleTierRule::minBoxes))
                .toList();
        List<TierInput> shapeCheck = sortedRules.stream()
                .map(r -> new TierInput(r.minBoxes(), r.maxBoxes(), BigDecimal.ONE))
                .toList();
        List<String> shapeErrors = validateTiers(shapeCheck);
        if (!shapeErrors.isEmpty()) {
            throw ApiException.badRequest("INVALID_TIERS", String.join("; ", shapeErrors));
        }
        for (WholesaleTierRule r : sortedRules) {
            String type = r.pricingType().trim().toUpperCase();
            if (!"PERCENT".equals(type) && !"PRICE".equals(type)) {
                throw ApiException.badRequest("INVALID_TIERS", "pricingType must be PERCENT or PRICE");
            }
            if ("PERCENT".equals(type) && (r.value().compareTo(BigDecimal.ZERO) < 0
                    || r.value().compareTo(new BigDecimal("100")) >= 0)) {
                throw ApiException.badRequest("INVALID_TIERS", "Percentage discount must be between 0 and 99.99");
            }
        }

        List<Product> products = productRepository.findAllById(req.productIds());
        if (products.isEmpty()) {
            throw ApiException.notFound("Products");
        }
        for (Product p : products) {
            BigDecimal baseBox = p.getRetailPrice().multiply(BigDecimal.valueOf(Math.max(1, p.getUnitsPerBox())));
            List<PriceTier> newTiers = new ArrayList<>();
            for (WholesaleTierRule r : sortedRules) {
                BigDecimal unitPrice;
                if ("PERCENT".equalsIgnoreCase(r.pricingType().trim())) {
                    BigDecimal factor = BigDecimal.ONE.subtract(
                            r.value().divide(new BigDecimal("100"), 6, RoundingMode.HALF_UP));
                    unitPrice = baseBox.multiply(factor).setScale(2, RoundingMode.HALF_UP);
                } else {
                    unitPrice = r.value().setScale(2, RoundingMode.HALF_UP);
                }
                PriceTier t = new PriceTier();
                t.setMinBoxes(r.minBoxes());
                t.setMaxBoxes(r.maxBoxes());
                t.setUnitPrice(unitPrice.max(BigDecimal.ZERO));
                newTiers.add(t);
            }
            p.replaceTiers(newTiers);
        }
        productRepository.flush();
        return products.stream().map(ProductDto::of).toList();
    }

    /** Order history keeps a name snapshot, so deleting a product never breaks old orders. */
    @Transactional
    public void delete(long id) {
        Product p = productRepository.findById(id).orElseThrow(() -> ApiException.notFound("Product"));
        productRepository.delete(p);
    }

    /**
     * Validates every row, then saves all valid rows in ONE transaction.
     * Invalid rows are reported with their reasons and are not saved.
     */
    @Transactional
    public BulkResult bulkCreate(List<ProductInput> rows) {
        if (rows == null || rows.isEmpty()) {
            throw ApiException.badRequest("EMPTY_BULK", "No products to save");
        }
        if (rows.size() > MAX_BULK_ROWS) {
            throw ApiException.badRequest("TOO_MANY_ROWS", "At most " + MAX_BULK_ROWS + " products per request");
        }
        Map<String, Optional<Category>> categoryCache = new HashMap<>();
        List<RowResult> results = new ArrayList<>(rows.size());
        List<Product> toSave = new ArrayList<>();
        List<Integer> toSaveIndex = new ArrayList<>();

        for (int i = 0; i < rows.size(); i++) {
            ProductInput in = rows.get(i);
            List<String> errors = in == null ? List.of("Row is empty") : validate(in, categoryCache);
            if (!errors.isEmpty()) {
                results.add(new RowResult(i, false, null, errors));
                continue;
            }
            Product p = new Product();
            apply(p, in, resolveCategory(in, categoryCache).orElseThrow());
            toSave.add(p);
            toSaveIndex.add(i);
            results.add(null);
        }

        List<Product> saved = productRepository.saveAll(toSave);
        productRepository.flush();
        for (int k = 0; k < saved.size(); k++) {
            int index = toSaveIndex.get(k);
            results.set(index, new RowResult(index, true, saved.get(k).getId(), List.of()));
        }
        int savedCount = saved.size();
        return new BulkResult(rows.size(), savedCount, rows.size() - savedCount, results);
    }

    // ------------------------------------------------------------------ validation

    /** Bean Validation + business rules; returns human-readable errors (empty when valid). */
    List<String> validate(ProductInput in, Map<String, Optional<Category>> categoryCache) {
        List<String> errors = new ArrayList<>();
        for (ConstraintViolation<ProductInput> v : validator.validate(in)) {
            errors.add(v.getPropertyPath() + ": " + v.getMessage());
        }
        if (resolveCategory(in, categoryCache).isEmpty()) {
            errors.add("category: not found" + (in.category() != null ? " ('" + in.category() + "')" : ""));
        }
        if (in.retailPrice() != null && in.salePrice() != null && in.salePrice().compareTo(in.retailPrice()) > 0) {
            errors.add("salePrice: must not be higher than retailPrice");
        }
        errors.addAll(validateTiers(in.tiers()));
        errors.addAll(validateVariants(in.variants()));
        return errors;
    }

    static List<String> validateVariants(List<VariantInput> variants) {
        List<String> errors = new ArrayList<>();
        if (variants == null || variants.isEmpty()) return errors;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < variants.size(); i++) {
            VariantInput v = variants.get(i);
            if (v == null || v.name() == null || v.name().isBlank()) {
                errors.add("variants[" + i + "]: name is required");
                continue;
            }
            String s = v.size() == null ? "" : v.size().trim();
            String key = v.name().trim().toLowerCase() + "|" + s.toLowerCase();
            if (!seen.add(key)) {
                errors.add("variants: duplicate variant '" + v.name().trim() + (s.isEmpty() ? "" : " · " + s) + "'");
            }
            if (v.stock() == null || v.stock() < 0) {
                errors.add("variants[" + i + "]: stock must be >= 0");
            }
        }
        return errors;
    }

    static List<String> validateTiers(List<TierInput> tiers) {
        List<String> errors = new ArrayList<>();
        if (tiers == null || tiers.isEmpty()) return errors;
        if (tiers.stream().anyMatch(t -> t == null || t.minBoxes() == null || t.unitPrice() == null)) {
            errors.add("tiers: every tier needs minBoxes and unitPrice");
            return errors;
        }
        List<TierInput> sorted = tiers.stream().sorted(Comparator.comparingInt(TierInput::minBoxes)).toList();
        for (int i = 0; i < sorted.size(); i++) {
            TierInput t = sorted.get(i);
            if (t.maxBoxes() != null && t.maxBoxes() < t.minBoxes()) {
                errors.add("tiers: max boxes must be >= min boxes (" + t.minBoxes() + "-" + t.maxBoxes() + ")");
            }
            if (i < sorted.size() - 1) {
                TierInput next = sorted.get(i + 1);
                if (t.maxBoxes() == null) {
                    errors.add("tiers: only the last tier can be open-ended (" + t.minBoxes() + "+)");
                } else if (next.minBoxes() <= t.maxBoxes()) {
                    errors.add("tiers: ranges overlap (" + t.minBoxes() + "-" + t.maxBoxes() + " and "
                            + next.minBoxes() + "-" + (next.maxBoxes() == null ? "+" : next.maxBoxes()) + ")");
                }
            }
        }
        return errors;
    }

    private Optional<Category> resolveCategory(ProductInput in, Map<String, Optional<Category>> cache) {
        if (in.categoryId() != null) {
            return cache.computeIfAbsent("id:" + in.categoryId(), k -> categoryRepository.findById(in.categoryId()));
        }
        if (in.category() != null && !in.category().isBlank()) {
            String key = in.category().trim();
            return cache.computeIfAbsent("name:" + key.toLowerCase(), k -> categoryRepository.findBySlug(key)
                    .or(() -> categoryRepository.findFirstByNameIgnoreCase(key)));
        }
        return Optional.empty();
    }

    private void apply(Product p, ProductInput in, Category category) {
        p.setCategory(category);
        p.setName(in.name().trim());
        p.setBrand(in.brand().trim());
        p.setDescription(blankToNull(in.description()));
        p.setHowToUse(blankToNull(in.howToUse()));
        p.setImages(in.images() == null ? new ArrayList<>()
                : new ArrayList<>(in.images().stream().map(String::trim).filter(s -> !s.isEmpty()).toList()));
        p.setRetailPrice(money(in.retailPrice()));
        p.setSalePrice(in.salePrice() == null ? null : money(in.salePrice()));
        p.setUnitsPerBox(in.unitsPerBox() == null ? 1 : in.unitsPerBox());
        p.setMoq(in.moq() == null ? 1 : in.moq());
        p.setStock(in.stock());
        p.setFeatured(in.featured() != null && in.featured());
        p.setActive(in.active() == null || in.active());
        List<PriceTier> tiers = in.tiers() == null ? List.of() : in.tiers().stream()
                .sorted(Comparator.comparingInt(TierInput::minBoxes))
                .map(t -> new PriceTier(t.minBoxes(), t.maxBoxes(), money(t.unitPrice())))
                .toList();
        if (p.getId() != null) {
            // remove old tiers first so the (product_id, min_boxes) unique key never collides
            p.getTiers().clear();
            productRepository.flush();
        }
        p.replaceTiers(tiers);

        // Sync variants in-place (preserve existing variant IDs without triggering orphanRemoval on kept rows)
        List<VariantInput> variantInputs = in.variants();
        if (variantInputs != null) {
            Map<Long, ProductVariant> existingById = new HashMap<>();
            for (ProductVariant ev : p.getVariants()) {
                if (ev.getId() != null) existingById.put(ev.getId(), ev);
            }
            java.util.Set<Long> keepIds = new java.util.HashSet<>();
            for (VariantInput vi : variantInputs) {
                if (vi.id() != null && existingById.containsKey(vi.id())) {
                    keepIds.add(vi.id());
                }
            }
            p.getVariants().removeIf(ev -> ev.getId() == null || !keepIds.contains(ev.getId()));
            if (p.getId() != null) {
                // Flush deletions first so removed variant names don't collide with newly added ones
                productRepository.flush();
            }

            int sort = 0;
            int totalStock = 0;
            for (VariantInput vi : variantInputs) {
                String vName = vi.name().trim();
                String vSize = blankToNull(vi.size());
                BigDecimal vPrice = vi.retailPrice() == null ? null : money(vi.retailPrice());
                int vStock = vi.stock() == null ? 0 : vi.stock();
                ProductVariant target = vi.id() != null ? existingById.get(vi.id()) : null;
                if (target != null) {
                    target.setName(vName);
                    target.setSize(vSize);
                    target.setRetailPrice(vPrice);
                    target.setStock(vStock);
                    target.setSortOrder(sort++);
                } else {
                    ProductVariant created = new ProductVariant(vName, vSize, vPrice, vStock, sort++);
                    created.setProduct(p);
                    p.getVariants().add(created);
                }
                totalStock += vStock;
            }
            if (!p.getVariants().isEmpty()) {
                p.setStock(totalStock);
            }
        }
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static ApiException invalid(List<String> errors) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR", "Invalid product",
                Map.of("errors", errors));
    }
}
