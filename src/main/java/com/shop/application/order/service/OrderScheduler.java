package com.shop.application.order.service;

import com.shop.application.order.entity.Order;
import com.shop.application.order.repository.OrderRepository;

import com.shop.config.AppProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Every minute:
 *  - PENDING orders past expires_at -> ABANDONED (stock released, Telegram message edited)
 *  - one reminder for PENDING orders that expire within the next 10 minutes
 * Each order is handled in its own transaction so one failure never blocks the others.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderScheduler {

    private final OrderRepository orderRepository;
    private final OrderPaymentService paymentService;
    private final AppProperties props;
    private final Clock clock;

    @Scheduled(fixedDelay = 60_000, initialDelay = 15_000)
    public void expirePendingOrders() {
        for (Long id : orderRepository.findIdsToExpire(clock.instant())) {
            try {
                if (paymentService.expire(id)) {
                    log.info("Order id={} abandoned (payment time limit reached)", id);
                }
            } catch (Exception e) {
                log.warn("Could not expire order id={}: {}", id, e.getMessage());
            }
        }
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    public void sendExpiryReminders() {
        Instant now = clock.instant();
        Instant until = now.plus(Duration.ofMinutes(props.getOrder().getReminderBeforeMinutes()));
        for (Long id : orderRepository.findIdsToRemind(now, until)) {
            try {
                paymentService.remind(id);
            } catch (Exception e) {
                log.warn("Could not send reminder for order id={}: {}", id, e.getMessage());
            }
        }
    }
}
