package com.shop.application.product.service;

import com.shop.application.product.dto.PromotionEventDtos.PromotionEventDto;
import com.shop.application.product.dto.PromotionEventDtos.PromotionEventInput;
import com.shop.application.product.entity.Product;
import com.shop.application.product.entity.PromotionEvent;
import com.shop.application.product.repository.ProductRepository;
import com.shop.application.product.repository.PromotionEventRepository;
import com.shop.common.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class PromotionEventService {

    private final PromotionEventRepository repository;
    private final ProductRepository productRepository;

    @Transactional(readOnly = true)
    public List<PromotionEventDto> list() {
        return repository.findAllWithProductsOrderByCreatedAtDesc().stream()
                .map(PromotionEventDto::of)
                .toList();
    }

    @Transactional
    public PromotionEventDto create(PromotionEventInput in) {
        PromotionEvent ev = new PromotionEvent();
        apply(ev, in);
        PromotionEvent saved = repository.saveAndFlush(ev);
        return PromotionEventDto.of(saved);
    }

    @Transactional
    public PromotionEventDto update(long id, PromotionEventInput in) {
        PromotionEvent ev = repository.findByIdWithProducts(id)
                .orElseThrow(() -> ApiException.notFound("Promotion event"));
        apply(ev, in);
        repository.flush();
        return PromotionEventDto.of(ev);
    }

    @Transactional
    public PromotionEventDto setEnabled(long id, boolean enabled) {
        PromotionEvent ev = repository.findByIdWithProducts(id)
                .orElseThrow(() -> ApiException.notFound("Promotion event"));
        ev.setEnabled(enabled);
        repository.flush();
        return PromotionEventDto.of(ev);
    }

    @Transactional
    public void delete(long id) {
        PromotionEvent ev = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound("Promotion event"));
        repository.delete(ev);
    }

    private void apply(PromotionEvent ev, PromotionEventInput in) {
        String type = in.discountType().trim().toUpperCase();
        if (!"PERCENT".equals(type) && !"PRICE".equals(type)) {
            throw ApiException.badRequest("INVALID_DISCOUNT_TYPE", "discountType must be PERCENT or PRICE");
        }
        String applyMode = in.applyMode() == null || in.applyMode().isBlank()
                ? "RETAIL"
                : in.applyMode().trim().toUpperCase();
        if (!"RETAIL".equals(applyMode) && !"WHOLESALE".equals(applyMode) && !"BOTH".equals(applyMode)) {
            throw ApiException.badRequest("INVALID_APPLY_MODE", "applyMode must be RETAIL, WHOLESALE, or BOTH");
        }
        BigDecimal value = in.discountValue().setScale(2, RoundingMode.HALF_UP);
        if ("PERCENT".equals(type) && (value.compareTo(BigDecimal.ZERO) <= 0
                || value.compareTo(new BigDecimal("100")) >= 0)) {
            throw ApiException.badRequest("INVALID_DISCOUNT", "Percentage discount must be between 0.01 and 99.99");
        }
        if ("PRICE".equals(type) && "BOTH".equals(applyMode)) {
            throw ApiException.badRequest("INVALID_DISCOUNT_TYPE",
                    "Use Percentage (%) discount when applying to both Retail and Wholesale");
        }
        if (in.startsAt() != null && in.endsAt() != null && !in.endsAt().isAfter(in.startsAt())) {
            throw ApiException.badRequest("INVALID_PROMO_WINDOW", "End date must be after start date");
        }

        Set<Long> uniqueIds = new LinkedHashSet<>(in.productIds());
        List<Product> products = productRepository.findAllById(uniqueIds);
        if (products.isEmpty()) {
            throw ApiException.notFound("Products");
        }
        if ("PRICE".equals(type) && "RETAIL".equals(applyMode)) {
            for (Product p : products) {
                if (value.compareTo(p.getRetailPrice()) >= 0) {
                    throw ApiException.badRequest("INVALID_SALE_PRICE",
                            "Sale price ($" + value + ") must be lower than retail price ($"
                                    + p.getRetailPrice() + ") for " + p.getName());
                }
            }
        }

        ev.setName(in.name().trim());
        ev.setDiscountType(type);
        ev.setDiscountValue(value);
        ev.setApplyMode(applyMode);
        ev.setStartsAt(in.startsAt());
        ev.setEndsAt(in.endsAt());
        if (in.enabled() != null) {
            ev.setEnabled(in.enabled());
        }
        ev.setProducts(new ArrayList<>(products));
    }
}
