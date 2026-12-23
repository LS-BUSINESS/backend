package com.shop.application.settings.controller;

import com.shop.common.CircuitBreaker;
import com.shop.common.CircuitBreakerRegistry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "Admin resilience")
@RestController
@RequestMapping("/api/admin/resilience")
@RequiredArgsConstructor
public class AdminResilienceController {

    private final CircuitBreakerRegistry registry;

    @Operation(summary = "Inspect live circuit breaker states (telegram, bakong)")
    @GetMapping("/circuit-breakers")
    public List<CircuitBreaker.Snapshot> circuitBreakers() {
        return registry.snapshots();
    }
}
