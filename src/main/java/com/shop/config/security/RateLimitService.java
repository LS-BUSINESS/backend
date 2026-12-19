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
        ORDER_READ(240, Duration.ofMinutes(1));

        final int capacity;
        final Duration period;

        Limit(int capacity, Duration period) {
            this.capacity = capacity;
            this.period = period;
        }
    }

    private record Entry(Bucket bucket, long createdAt) {
    }

    private final Map<String, Entry> buckets = new ConcurrentHashMap<>();

    public void check(Limit limit, String clientKey) {
        Entry entry = buckets.computeIfAbsent(limit.name() + ":" + clientKey, k -> new Entry(
                Bucket.builder()
                        .addLimit(Bandwidth.builder().capacity(limit.capacity)
                                .refillGreedy(limit.capacity, limit.period).build())
                        .build(),
                System.currentTimeMillis()));
        ConsumptionProbe probe = entry.bucket().tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            long waitSeconds = Math.max(1, Duration.ofNanos(probe.getNanosToWaitForRefill()).toSeconds());
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                    "Too many requests, please try again in " + waitSeconds + " seconds",
                    Map.of("retryAfterSeconds", waitSeconds));
        }
    }

    /** Drop old buckets so memory does not grow forever. */
    @Scheduled(fixedDelay = 15 * 60 * 1000)
    public void cleanup() {
        long cutoff = System.currentTimeMillis() - Duration.ofHours(1).toMillis();
        buckets.entrySet().removeIf(e -> e.getValue().createdAt() < cutoff);
    }
}
