package com.shop.application.order.service;

import com.shop.application.order.dto.PricingDtos;
import com.shop.application.order.entity.SellingMode;

import com.shop.config.AppProperties;
import com.shop.application.order.dto.PricingDtos.CartQuote;
import com.shop.application.product.entity.Product;
import com.shop.application.product.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PricingService {

    private final ProductRepository productRepository;
    private final AppProperties props;

    @Transactional(readOnly = true)
    public CartQuote quote(SellingMode mode, List<PricingDtos.CartItemRequest> items) {
        Map<Long, Integer> requested = PricingCalculator.merge(items);
        Map<Long, Product> products = productRepository.findAllWithCategoryByIdIn(requested.keySet()).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        // touch tiers & promotions inside the transaction (batch fetched)
        products.values().forEach(p -> {
            p.getTiers().size();
            p.getPromotions().size();
        });
        return PricingCalculator.quote(mode, requested, products, props.getOrder().getWholesaleMinOrder());
    }
}
