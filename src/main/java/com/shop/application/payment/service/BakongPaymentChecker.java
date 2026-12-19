package com.shop.application.payment.service;

import com.shop.application.order.dto.OrderMd5Ref;
import com.shop.application.order.entity.Order;
import com.shop.application.order.repository.OrderRepository;
import com.shop.application.order.service.OrderPaymentService;
import com.shop.application.order.service.OrderPaymentService.BakongOutcome;
import com.shop.application.payment.service.BakongClient.CheckResult;
import com.shop.application.payment.service.BakongClient.Problem;
import com.shop.application.payment.service.BakongClient.Transaction;
import com.shop.application.settings.dto.SettingField;
import com.shop.application.settings.dto.SettingsChangedEvent;
import com.shop.config.AppProperties;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Automatic payment detection: every 1, 2 or 3 seconds (MOP setting "check interval") the md5 of every
 * open order's dynamic KHQR is sent to the Bakong API in one batch. A found transaction marks the order
 * paid (see {@link OrderPaymentService#confirmByBakong}), which notifies the client and the admin channel.
 * Pauses itself on authentication / network problems so the API is not hammered.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BakongPaymentChecker {

    /** Abandoned orders are still checked this long, to catch (and report) late payments. */
    private static final Duration LATE_WINDOW = Duration.ofMinutes(30);
    private static final Duration MAX_ORDER_AGE = Duration.ofDays(2);

    private final AppProperties props;
    private final BakongClient client;
    private final OrderRepository orderRepository;
    private final OrderPaymentService paymentService;
    private final Clock clock;

    private volatile boolean running;
    private Thread thread;

    private volatile Instant lastCheckAt;
    private volatile Instant lastOkAt;
    private volatile Problem lastProblem = Problem.NONE;
    private volatile String lastProblemMessage;
    private volatile Instant pausedUntil = Instant.EPOCH;
    private volatile Instant lastProblemLoggedAt = Instant.EPOCH;

    public record Status(boolean active, int intervalSeconds, Instant lastCheckAt, Instant lastOkAt,
                         String lastProblem, String lastProblemMessage) {
    }

    public enum CheckNow { PAID, NOT_YET, MISMATCH, NOT_AVAILABLE, ERROR }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (running) return;
        running = true;
        thread = new Thread(this::loop, "bakong-checker");
        thread.setDaemon(true);
        thread.start();
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (thread != null) thread.interrupt();
    }

    @EventListener(SettingsChangedEvent.class)
    public void onSettingsChanged(SettingsChangedEvent event) {
        if (event.fields().stream().anyMatch(f -> f.section() == SettingField.Section.PAYMENT)) {
            pausedUntil = Instant.EPOCH;
            lastProblem = Problem.NONE;
            lastProblemMessage = null;
        }
    }

    public Status status() {
        var k = props.getKhqr();
        return new Status(k.isAutoCheckActive(), k.intervalSeconds(), lastCheckAt, lastOkAt,
                lastProblem == Problem.NONE ? null : lastProblem.name(), lastProblemMessage);
    }

    private void loop() {
        log.info("Bakong payment checker started");
        while (running) {
            try {
                Thread.sleep(props.getKhqr().intervalSeconds() * 1000L);
                if (!props.getKhqr().isAutoCheckActive() || clock.instant().isBefore(pausedUntil)) continue;
                tick();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                log.warn("Bakong check failed: {}", e.getMessage(), e);
            }
        }
    }

    /** One round: all open orders with a KHQR md5, one API call. */
    void tick() {
        Instant now = clock.instant();
        List<OrderMd5Ref> refs = orderRepository.findOpenMd5(now.minus(LATE_WINDOW), now.minus(MAX_ORDER_AGE),
                PageRequest.of(0, BakongClient.MAX_BATCH));
        if (refs.isEmpty()) return;
        lastCheckAt = now;
        Map<String, Long> byMd5 = refs.stream()
                .collect(Collectors.toMap(OrderMd5Ref::md5, OrderMd5Ref::id, (a, b) -> a));
        CheckResult result = client.check(List.copyOf(byMd5.keySet()));
        if (result.problem() != Problem.NONE) {
            onProblem(result);
            return;
        }
        lastOkAt = now;
        lastProblem = Problem.NONE;
        lastProblemMessage = null;
        result.found().forEach((md5, tx) -> {
            Long orderId = byMd5.get(md5);
            if (orderId != null) apply(orderId, tx);
        });
    }

    /** "🔄 Check payment" button / admin: checks one order right now. */
    public CheckNow checkNow(Order order) {
        if (order.getKhqrMd5() == null || props.getKhqr().getBakongApiToken() == null
                || props.getKhqr().getBakongApiToken().isBlank()) {
            return CheckNow.NOT_AVAILABLE;
        }
        CheckResult result = client.checkOne(order.getKhqrMd5());
        if (result.problem() != Problem.NONE) {
            onProblem(result);
            return CheckNow.ERROR;
        }
        Transaction tx = result.found().get(order.getKhqrMd5());
        if (tx == null) return CheckNow.NOT_YET;
        BakongOutcome outcome = apply(order.getId(), tx);
        return outcome == BakongOutcome.MISMATCH ? CheckNow.MISMATCH : CheckNow.PAID;
    }

    private BakongOutcome apply(long orderId, Transaction tx) {
        try {
            return paymentService.confirmByBakong(orderId, tx.hash(), tx.amount(), tx.currency(), tx.fromAccountId(),
                    tx.toAccountId());
        } catch (Exception e) {
            log.warn("Could not apply Bakong payment {} to order id={}: {}", tx.hash(), orderId, e.getMessage());
            return BakongOutcome.IGNORED;
        }
    }

    private void onProblem(CheckResult result) {
        Instant now = clock.instant();
        lastProblem = result.problem();
        lastProblemMessage = result.message();
        Duration backoff = switch (result.problem()) {
            case UNAUTHORIZED -> Duration.ofMinutes(2);
            case NO_TOKEN -> Duration.ofMinutes(1);
            default -> Duration.ofSeconds(15);
        };
        pausedUntil = now.plus(backoff);
        if (lastProblemLoggedAt.plusSeconds(60).isBefore(now)) {
            lastProblemLoggedAt = now;
            log.warn("Bakong check paused for {}s ({}): {}", backoff.toSeconds(), result.problem(), result.message());
        }
    }
}
