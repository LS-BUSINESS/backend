package com.shop.application.product.controller;

import com.shop.application.product.dto.PromotionEventDtos.EnabledRequest;
import com.shop.application.product.dto.PromotionEventDtos.PromotionEventDto;
import com.shop.application.product.dto.PromotionEventDtos.PromotionEventInput;
import com.shop.application.product.service.PromotionEventService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "Admin promotions")
@RestController
@RequestMapping("/api/admin/promotions")
@RequiredArgsConstructor
public class AdminPromotionController {

    private final PromotionEventService service;

    @Operation(summary = "List all promotion events")
    @GetMapping
    public List<PromotionEventDto> list() {
        return service.list();
    }

    @Operation(summary = "Create a new promotion event")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PromotionEventDto create(@Valid @RequestBody PromotionEventInput in) {
        return service.create(in);
    }

    @Operation(summary = "Update a promotion event")
    @PutMapping("/{id}")
    public PromotionEventDto update(@PathVariable long id, @Valid @RequestBody PromotionEventInput in) {
        return service.update(id, in);
    }

    @Operation(summary = "Enable or disable a promotion event")
    @PatchMapping("/{id}/enabled")
    public PromotionEventDto setEnabled(@PathVariable long id, @Valid @RequestBody EnabledRequest req) {
        return service.setEnabled(id, req.enabled());
    }

    @Operation(summary = "Delete a promotion event")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
