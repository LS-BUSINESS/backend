package com.shop.common;

import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Lightweight, thread-safe 3-state circuit breaker (CLOSED -> OPEN -> HALF_OPEN -> CLOSED)
 * for protecting outbound integrations (Telegram Bot API, Bakong Open API) against cascading
 * timeouts and outages.
 */
@Slf4j
public class CircuitBreaker {

    public enum State { CLOSED, OPEN, HALF_OPEN }

    public record Snapshot(String name, State state, int consecutiveFailures, Instant openUntil) {
    }

    private final String name;
    private final int failureThreshold;
    private final Duration openDuration;
    private final Clock clock;

    private State state = State.CLOSED;
    private int consecutiveFailures = 0;
    private Instant openUntil = Instant.EPOCH;
    private boolean halfOpenProbeInFlight = false;

    public CircuitBreaker(String name, int failureThreshold, Duration openDuration, Clock clock) {
        this.name = name;
        this.failureThreshold = Math.max(1, failureThreshold);
        this.openDuration = openDuration;
        this.clock = clock;
    }

    /** Returns true if a call is permitted; false when the circuit is OPEN (fail-fast). */
    public synchronized boolean allowRequest() {
        Instant now = clock.instant();
        if (state == State.CLOSED) {
            return true;
        }
        if (state == State.OPEN) {
            if (!now.isBefore(openUntil)) {
                state = State.HALF_OPEN;
                halfOpenProbeInFlight = true;
                log.info("CircuitBreaker [{}] transitioning OPEN -> HALF_OPEN (probing recovery)", name);
                return true;
            }
            return false;
        }
        // HALF_OPEN: allow only one probe request at a time
        if (!halfOpenProbeInFlight) {
            halfOpenProbeInFlight = true;
            return true;
        }
        return false;
    }

    public synchronized void recordSuccess() {
        if (state != State.CLOSED) {
            log.info("CircuitBreaker [{}] transitioning {} -> CLOSED (recovered)", name, state);
        }
        state = State.CLOSED;
        consecutiveFailures = 0;
        openUntil = Instant.EPOCH;
        halfOpenProbeInFlight = false;
    }

    public synchronized void recordFailure() {
        Instant now = clock.instant();
        halfOpenProbeInFlight = false;
        consecutiveFailures++;
        if (state == State.HALF_OPEN || consecutiveFailures >= failureThreshold) {
            State prev = state;
            state = State.OPEN;
            openUntil = now.plus(openDuration);
            if (prev != State.OPEN) {
                log.warn("CircuitBreaker [{}] transitioning {} -> OPEN for {}s after {} consecutive failure(s)",
                        name, prev, openDuration.toSeconds(), consecutiveFailures);
            }
        }
    }

    public synchronized void reset() {
        state = State.CLOSED;
        consecutiveFailures = 0;
        openUntil = Instant.EPOCH;
        halfOpenProbeInFlight = false;
    }

    public synchronized Snapshot snapshot() {
        Instant now = clock.instant();
        State effective = (state == State.OPEN && !now.isBefore(openUntil)) ? State.HALF_OPEN : state;
        return new Snapshot(name, effective, consecutiveFailures, effective == State.OPEN ? openUntil : null);
    }
}
