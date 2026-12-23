package com.shop.common;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Central registry of named circuit breakers so health/admin endpoints can inspect them. */
@Component
public class CircuitBreakerRegistry {

    private final Clock clock;
    private final Map<String, CircuitBreaker> breakers = new ConcurrentHashMap<>();

    public CircuitBreakerRegistry(Clock clock) {
        this.clock = clock;
    }

    public CircuitBreaker getOrCreate(String name, int failureThreshold, Duration openDuration) {
        return breakers.computeIfAbsent(name, n -> new CircuitBreaker(n, failureThreshold, openDuration, clock));
    }

    public List<CircuitBreaker.Snapshot> snapshots() {
        return breakers.values().stream()
                .map(CircuitBreaker::snapshot)
                .toList();
    }
}
