package com.shop.common;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class CircuitBreakerTest {

    @Test
    void transitionsClosedToOpenToHalfOpenAndRecovers() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
        Clock clock = new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };

        CircuitBreaker cb = new CircuitBreaker("telegram", 3, Duration.ofSeconds(30), clock);
        assertThat(cb.allowRequest()).isTrue();
        cb.recordFailure();
        cb.recordFailure();
        assertThat(cb.snapshot().state()).isEqualTo(CircuitBreaker.State.CLOSED);

        // 3rd failure opens the circuit
        cb.recordFailure();
        assertThat(cb.snapshot().state()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(cb.allowRequest()).isFalse();

        // After 30s, circuit transitions to HALF_OPEN and permits only one probe at a time
        now.set(now.get().plusSeconds(31));
        assertThat(cb.allowRequest()).isTrue();
        assertThat(cb.allowRequest()).isFalse();

        // Failed probe re-opens immediately
        cb.recordFailure();
        assertThat(cb.snapshot().state()).isEqualTo(CircuitBreaker.State.OPEN);

        // Next recovery window -> successful probe closes circuit
        now.set(now.get().plusSeconds(31));
        assertThat(cb.allowRequest()).isTrue();
        cb.recordSuccess();
        assertThat(cb.snapshot().state()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(cb.snapshot().consecutiveFailures()).isZero();
    }
}
