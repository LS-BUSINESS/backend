package com.shop.application.product.controller;

import com.shop.application.product.repository.ProductSpecs;
import com.shop.application.product.service.ProductService;

import com.shop.common.PageResponse;
import com.shop.application.product.dto.ProductDtos.ProductDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

@Tag(name = "Products (public)")
@RestController
@RequestMapping("/api/products")
@RequiredArgsConstructor
public class ProductController {

    private final ProductService service;

    @Operation(summary = "Search products. sort = newest | price_asc | price_desc | name | featured")
    @GetMapping
    public PageResponse<ProductDto> search(@RequestParam(required = false) String category,
                                           @RequestParam(required = false) String brand,
                                           @RequestParam(required = false) String search,
                                           @RequestParam(required = false) String mode,
                                           @RequestParam(required = false) BigDecimal minPrice,
                                           @RequestParam(required = false) BigDecimal maxPrice,
                                           @RequestParam(required = false) Boolean featured,
                                           @RequestParam(defaultValue = "newest") String sort,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "12") int size) {
        // "mode" is accepted for API symmetry: every product is sold in both modes,
        // the frontend shows retail or wholesale prices from the same DTO.
        return service.search(new ProductSpecs.Filter(search, category, null, brand, minPrice, maxPrice,
                true, featured, sort), page, size);
    }

    @GetMapping("/brands")
    public List<String> brands() {
        return service.brands();
    }

    @GetMapping("/{id}")
    public ProductDto get(@PathVariable long id) {
        return service.getPublic(id);
    }
}
