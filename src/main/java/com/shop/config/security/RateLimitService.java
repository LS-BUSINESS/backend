package com.shop.config.security;

import com.shop.common.ApiException;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory Bucket4j rate limiting keyed by "action:ip". */
@Service
public class RateLimitService {

    public enum Limit {
        LOGIN(10, Duration.ofMinutes(1)),
        PIN(10, Duration.ofMinutes(1)),
        REFRESH(30, Duration.ofMinutes(1)),
        ORDER_CREATE(15, Duration.ofMinutes(1)),
        PRICE_CHECK(120, Duration.ofMinutes(1)),
        ORDER_READ(240, Duration.ofMinutes(1)),
        PUBLIC_API(180, Duration.ofMinutes(1)),
        ADMIN_API(240, Duration.ofMinutes(1)),
        UPLOAD(30, Duration.ofMinutes(1));

        final int capacity;
        final Duration period;

        Limit(int capacity, Duration period) {
            this.capacity = capacity;
            this.period = period;
        }

        public int capacity() {
            return capacity;
        }
    }

    public record ProbeResult(boolean allowed, long remaining, long retryAfterSeconds) {
    }

    private record Entry(Bucket bucket, long createdAt) {
    }

    private final Map<String, Entry> buckets = new ConcurrentHashMap<>();

    public ProbeResult tryConsume(Limit limit, String clientKey) {
        Entry entry = buckets.computeIfAbsent(limit.name() + ":" + clientKey, k -> new Entry(
                Bucket.builder()
                        .addLimit(Bandwidth.builder().capacity(limit.capacity)
                                .refillGreedy(limit.capacity, limit.period).build())
                        .build(),
                System.currentTimeMillis()));
        ConsumptionProbe probe = entry.bucket().tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            return new ProbeResult(true, probe.getRemainingTokens(), 0);
        }
        long waitSeconds = Math.max(1, Duration.ofNanos(probe.getNanosToWaitForRefill()).toSeconds());
        return new ProbeResult(false, 0, waitSeconds);
    }

    public void check(Limit limit, String clientKey) {
        ProbeResult res = tryConsume(limit, clientKey);
        if (!res.allowed()) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                    "Too many requests, please try again in " + res.retryAfterSeconds() + " seconds",
                    Map.of("retryAfterSeconds", res.retryAfterSeconds()));
        }
    }

    /** Drop old buckets so memory does not grow forever. */
    @Scheduled(fixedDelay = 15 * 60 * 1000)
    public void cleanup() {
        long cutoff = System.currentTimeMillis() - Duration.ofHours(1).toMillis();
        buckets.entrySet().removeIf(e -> e.getValue().createdAt() < cutoff);
    }
}
