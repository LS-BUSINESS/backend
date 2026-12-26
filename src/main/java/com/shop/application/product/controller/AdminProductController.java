package com.shop.application.product.controller;

import com.shop.application.product.repository.ProductSpecs;
import com.shop.application.product.service.ProductImportParser;
import com.shop.application.product.service.ProductService;

import com.shop.common.PageResponse;
import com.shop.application.product.dto.ProductDtos.ActiveRequest;
import com.shop.application.product.dto.ProductDtos.BulkResult;
import com.shop.application.product.dto.ProductDtos.BulkWholesaleTiersRequest;
import com.shop.application.product.dto.ProductDtos.ClearPromotionRequest;
import com.shop.application.product.dto.ProductDtos.ProductDto;
import com.shop.application.product.dto.ProductDtos.ProductInput;
import com.shop.application.product.dto.ProductDtos.PromotionRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Tag(name = "Admin products")
@RestController
@RequestMapping("/api/admin/products")
@RequiredArgsConstructor
public class AdminProductController {

    private final ProductService service;
    private final ProductImportParser importParser;

    @GetMapping
    public PageResponse<ProductDto> list(@RequestParam(required = false) String search,
                                         @RequestParam(required = false) Long categoryId,
                                         @RequestParam(required = false) Boolean active,
                                         @RequestParam(defaultValue = "newest") String sort,
                                         @RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "25") int size) {
        return service.search(new ProductSpecs.Filter(search, null, categoryId, null, null, null,
                active, null, sort), page, size);
    }

    @GetMapping("/{id}")
    public ProductDto get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProductDto create(@RequestBody ProductInput in) {
        return service.create(in);
    }

    @PutMapping("/{id}")
    public ProductDto update(@PathVariable long id, @RequestBody ProductInput in) {
        return service.update(id, in);
    }

    @PatchMapping("/{id}/active")
    public ProductDto setActive(@PathVariable long id, @Valid @RequestBody ActiveRequest req) {
        return service.setActive(id, req.active());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Apply a scheduled discount/promotion to one or multiple products")
    @PostMapping("/promotions/apply")
    public List<ProductDto> applyPromotion(@Valid @RequestBody PromotionRequest req) {
        return service.applyPromotion(req);
    }

    @Operation(summary = "Remove discount/promotion from one or multiple products")
    @PostMapping("/promotions/clear")
    public List<ProductDto> clearPromotions(@Valid @RequestBody ClearPromotionRequest req) {
        return service.clearPromotions(req);
    }

    @Operation(summary = "Apply custom wholesale box ranges and discounts to one or multiple products")
    @PostMapping("/wholesale-tiers/bulk")
    public List<ProductDto> applyWholesaleTiers(@Valid @RequestBody BulkWholesaleTiersRequest req) {
        return service.applyWholesaleTiers(req);
    }

    @Operation(summary = "Create many products in one request; returns a result per row")
    @PostMapping("/bulk")
    public BulkResult bulk(@RequestBody List<ProductInput> rows) {
        return service.bulkCreate(rows);
    }

    @Operation(summary = "Import CSV/Excel. dryRun=true only parses and returns the rows (to fill the editor)")
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Object importFile(@RequestPart("file") MultipartFile file,
                             @RequestParam(defaultValue = "false") boolean dryRun) {
        List<ProductInput> rows = importParser.parse(file);
        return dryRun ? rows : service.bulkCreate(rows);
    }
}
