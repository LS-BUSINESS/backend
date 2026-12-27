package com.shop.application.order.service;

import com.shop.application.order.entity.Order;
import com.shop.application.order.entity.OrderItem;
import com.shop.application.order.entity.OrderStatus;
import com.shop.application.order.repository.OrderRepository;

import com.shop.common.ApiException;
import com.shop.config.AppProperties;
import com.shop.application.product.repository.ProductRepository;
import com.shop.application.product.repository.ProductVariantRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * The ONE place where payment-related order status changes happen.
 * Used by the public website, the admin panel, the Telegram bot (client + owner
 * buttons)
 * and the scheduler, so all of them always stay in sync.
 * Every method locks the order row (SELECT ... FOR UPDATE) to serialise
 * concurrent actions.
 */
@Slf4j
@Service
public class OrderPaymentService {

    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final ProductVariantRepository variantRepository;
    private final OrderNotifier notifier;
    private final AppProperties props;
    private final Clock clock;

    @Autowired
    public OrderPaymentService(OrderRepository orderRepository, ProductRepository productRepository,
                               ProductVariantRepository variantRepository, OrderNotifier notifier,
                               AppProperties props, Clock clock) {
        this.orderRepository = orderRepository;
        this.productRepository = productRepository;
        this.variantRepository = variantRepository;
        this.notifier = notifier;
        this.props = props;
        this.clock = clock;
    }

    /** Backwards-compatible constructor for unit tests without ProductVariantRepository. */
    public OrderPaymentService(OrderRepository orderRepository, ProductRepository productRepository,
                               OrderNotifier notifier, AppProperties props, Clock clock) {
        this(orderRepository, productRepository, null, notifier, props, clock);
    }

    /**
     * After expires_at, orders with a dynamic KHQR stay PENDING this long so a
     * last-second payment is found.
     */
    public static final Duration BAKONG_GRACE = Duration.ofMinutes(3);
    public static final String BAKONG_ACTOR = "Bakong (auto)";

    public enum LinkOutcome {
        NOT_FOUND, LINKED_TO_OTHER, PENDING, SUBMITTED, PAID, EXPIRED, CANCELLED
    }

    public record LinkResult(LinkOutcome outcome, Order order) {
    }

    /**
     * /start &lt;token&gt;: links the Telegram chat to the order (first chat only).
     */
    @Transactional
    public LinkResult linkTelegram(String startToken, long chatId, String username) {
        if (startToken == null || !startToken.matches("[A-Za-z0-9_-]{1,64}")) {
            return new LinkResult(LinkOutcome.NOT_FOUND, null);
        }
        Optional<Order> found = orderRepository.findByStartTokenForUpdate(startToken);
        if (found.isEmpty())
            return new LinkResult(LinkOutcome.NOT_FOUND, null);
        Order order = found.get();
        order.getItems().size();

        if (order.getTelegramChatId() != null && order.getTelegramChatId() != chatId) {
            return new LinkResult(LinkOutcome.LINKED_TO_OTHER, order);
        }
        if (order.getTelegramChatId() == null) {
            order.setTelegramChatId(chatId);
            order.setTelegramUsername(username);
        }
        return new LinkResult(switch (order.getStatus()) {
            case PENDING -> order.isExpired(clock.instant()) ? LinkOutcome.EXPIRED : LinkOutcome.PENDING;
            case PAYMENT_SUBMITTED -> LinkOutcome.SUBMITTED;
            case SUCCESS, COMPLETED -> LinkOutcome.PAID;
            case ABANDONED -> LinkOutcome.EXPIRED;
            case CANCELLED -> LinkOutcome.CANCELLED;
        }, order);
    }

    /**
     * [✅ Mark as paid] — only the linked chat, only while PENDING and not expired.
     */
    @Transactional
    public Order markPaid(String orderNumber, long chatId) {
        Order order = lockByNumber(orderNumber);
        requireLinkedChat(order, chatId);
        if (order.getStatus() == OrderStatus.PENDING && order.isExpired(clock.instant())) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_EXPIRED", "Order has expired",
                    Map.of("status", order.getStatus().name()));
        }
        if (order.getStatus() == OrderStatus.PENDING && !props.getKhqr().isAutoCheckActive() && !order.hasProof()) {
            throw ApiException.badRequest("PROOF_REQUIRED",
                    "Please upload your payment receipt photo first");
        }
        order.transitionTo(OrderStatus.PAYMENT_SUBMITTED);
        order.setPaidMarkedAt(clock.instant());
        notifier.paymentSubmitted(order.getId());
        return order;
    }

    /** Owner / admin confirms the payment: PAYMENT_SUBMITTED -> SUCCESS. */
    @Transactional
    public Order confirm(long orderId, String actor) {
        Order order = lockById(orderId);
        if (order.getStatus() != OrderStatus.PAYMENT_SUBMITTED) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATUS",
                    "Order is in status " + order.getStatus() + " and cannot be confirmed manually",
                    Map.of("status", order.getStatus().name()));
        }
        order.transitionTo(OrderStatus.SUCCESS);
        order.setConfirmedAt(clock.instant());
        order.setConfirmedBy(truncate(actor, 150));
        order.setPaidVia("MANUAL");
        notifier.confirmed(order.getId(), actor);
        return order;
    }

    public enum BakongOutcome {
        PAID, MISMATCH, LATE, IGNORED
    }

    /**
     * A payment for this order's KHQR was found by the Bakong API.
     * <ul>
     * <li>amount, currency and receiving account match: PENDING / PAYMENT_SUBMITTED
     * -> SUCCESS</li>
     * <li>something does not match: the owner has to check it (PAYMENT_SUBMITTED
     * with Confirm / Reject)</li>
     * <li>the order was already abandoned (stock released): the owner is alerted to
     * contact the client</li>
     * </ul>
     * The transaction hash is saved in every case so a payment is processed only
     * once.
     */
    @Transactional
    public BakongOutcome confirmByBakong(long orderId, String hash, BigDecimal amount, String currency,
            String fromAccount, String toAccount) {
        Order order = lockById(orderId);
        if (order.getBakongHash() != null)
            return BakongOutcome.IGNORED;
        Instant now = clock.instant();
        order.setBakongHash(truncate(hash, 128));
        order.setPaidAmount(amount);
        order.setPaidFromAccount(truncate(fromAccount, 100));
        boolean matches = paymentMatches(order.getTotal(), amount, currency, toAccount,
                props.getKhqr().getBakongAccountId());
        switch (order.getStatus()) {
            case PENDING, PAYMENT_SUBMITTED -> {
                if (matches) {
                    order.transitionTo(OrderStatus.SUCCESS);
                    if (order.getPaidMarkedAt() == null)
                        order.setPaidMarkedAt(now);
                    order.setConfirmedAt(now);
                    order.setConfirmedBy(BAKONG_ACTOR);
                    order.setPaidVia("BAKONG");
                    notifier.paidByBakong(order.getId());
                    log.info("Order {} paid (Bakong {} {})", order.getOrderNumber(), amount, currency);
                    return BakongOutcome.PAID;
                }
                boolean wasPending = order.getStatus() == OrderStatus.PENDING;
                if (wasPending) {
                    order.transitionTo(OrderStatus.PAYMENT_SUBMITTED);
                    order.setPaidMarkedAt(now);
                }
                log.warn("Order {}: Bakong payment does not match ({} {} to {}, expected {} USD)",
                        order.getOrderNumber(), amount, currency, toAccount, order.getTotal());
                notifier.paymentMismatch(order.getId(), wasPending);
                return BakongOutcome.MISMATCH;
            }
            case ABANDONED -> {
                log.warn("Order {}: payment received after the order expired", order.getOrderNumber());
                notifier.paidAfterExpiry(order.getId());
                return BakongOutcome.LATE;
            }
            default -> {
                return BakongOutcome.IGNORED;
            }
        }
    }

    /** Exact USD amount (or more) sent to the shop's Bakong account. */
    static boolean paymentMatches(BigDecimal total, BigDecimal amount, String currency, String toAccount,
            String shopAccount) {
        if (amount == null || total == null)
            return false;
        if (currency != null && !currency.isBlank() && !"USD".equalsIgnoreCase(currency.trim()))
            return false;
        if (amount.setScale(2, java.math.RoundingMode.HALF_UP)
                .compareTo(total.setScale(2, java.math.RoundingMode.HALF_UP)) < 0) {
            return false;
        }
        return toAccount == null || toAccount.isBlank() || shopAccount == null || shopAccount.isBlank()
                || toAccount.trim().equalsIgnoreCase(shopAccount.trim());
    }

    /** Owner / admin rejects: back to PENDING with 15 more minutes. */
    @Transactional
    public Order reject(long orderId, String actor) {
        Order order = lockById(orderId);
        order.transitionTo(OrderStatus.PENDING);
        order.setExpiresAt(clock.instant().plus(Duration.ofMinutes(props.getOrder().getRejectExtensionMinutes())));
        order.setRejectCount(order.getRejectCount() + 1);
        order.setPaidMarkedAt(null);
        order.setReminderSentAt(null);
        order.setPaymentProofFileId(null);
        order.setPaymentProofObject(null);
        notifier.rejected(order.getId(), actor);
        return order;
    }

    /** Admin accepts a paid order (SUCCESS) to notify the customer it is being prepared. */
    @Transactional
    public Order accept(long orderId, String actor) {
        Order order = lockById(orderId);
        if (order.getStatus() != OrderStatus.SUCCESS) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATUS",
                    "Only paid orders can be accepted",
                    Map.of("status", order.getStatus().name()));
        }
        if (order.getAcceptedAt() != null) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_ACCEPTED",
                    "Order was already accepted");
        }
        order.setAcceptedAt(clock.instant());
        order.setAcceptedBy(truncate(actor, 150));
        notifier.accepted(order.getId(), actor);
        return order;
    }

    /** SUCCESS -> COMPLETED (handed over to the customer). */
    @Transactional
    public Order complete(long orderId, String actor) {
        Order order = lockById(orderId);
        order.transitionTo(OrderStatus.COMPLETED);
        order.setCompletedAt(clock.instant());
        notifier.completed(order.getId(), actor);
        return order;
    }

    /** Admin cancel: allowed while PENDING or PAYMENT_SUBMITTED. Releases stock. */
    @Transactional
    public Order cancelByAdmin(long orderId, String actor) {
        Order order = lockById(orderId);
        cancel(order);
        notifier.cancelled(order.getId(), actor, false);
        return order;
    }

    /**
     * Client cancel from the website (needs the access token): only while PENDING.
     */
    @Transactional
    public Order cancelByClientWeb(String orderNumber, String accessToken) {
        Order order = lockByNumber(orderNumber);
        if (!com.shop.common.Tokens.safeEquals(order.getAccessToken(), accessToken)) {
            throw ApiException.notFound("Order");
        }
        requirePendingForClient(order);
        cancel(order);
        notifier.cancelled(order.getId(), "customer", true);
        return order;
    }

    /** Client cancel from Telegram: only the linked chat, only while PENDING. */
    @Transactional
    public Order cancelByClientTelegram(String orderNumber, long chatId) {
        Order order = lockByNumber(orderNumber);
        requireLinkedChat(order, chatId);
        requirePendingForClient(order);
        cancel(order);
        notifier.cancelled(order.getId(), "customer", true);
        return order;
    }

    /**
     * Scheduler: PENDING past expires_at -> ABANDONED. PAYMENT_SUBMITTED is never
     * auto-abandoned.
     */
    @Transactional
    public boolean expire(long orderId) {
        Order order = lockById(orderId);
        Instant now = clock.instant();
        if (order.getStatus() != OrderStatus.PENDING || !order.isExpired(now)) {
            return false;
        }
        if (order.getKhqrMd5() != null && order.getBakongHash() == null && props.getKhqr().isAutoCheckActive()
                && !order.getExpiresAt().isBefore(now.minus(BAKONG_GRACE))) {
            return false; // still in the grace period for a last-second payment
        }
        order.transitionTo(OrderStatus.ABANDONED);
        releaseStock(order);
        notifier.expired(order.getId());
        return true;
    }

    /** Scheduler: one reminder per PENDING order shortly before it expires. */
    @Transactional
    public boolean remind(long orderId) {
        Order order = lockById(orderId);
        Instant now = clock.instant();
        if (order.getStatus() != OrderStatus.PENDING || order.getReminderSentAt() != null
                || order.getTelegramChatId() == null || !order.getExpiresAt().isAfter(now)) {
            return false;
        }
        order.setReminderSentAt(now);
        long minutesLeft = Math.max(1, Duration.between(now, order.getExpiresAt()).toMinutes());
        notifier.reminder(order.getId(), minutesLeft);
        return true;
    }

    /**
     * Photo sent by the client while PENDING (before Mark as paid) or PAYMENT_SUBMITTED -> stored as
     * payment proof.
     */
    @Transactional
    public Optional<Order> attachProof(long chatId, String fileId) {
        Instant now = clock.instant();
        Optional<Order> pending = orderRepository.findFirstByTelegramChatIdAndStatusOrderByCreatedAtDesc(
                chatId, OrderStatus.PENDING);
        if (pending.isPresent() && !pending.get().isExpired(now)) {
            Order order = lockById(pending.get().getId());
            if (order.getStatus() == OrderStatus.PENDING && !order.isExpired(now)) {
                order.setPaymentProofFileId(truncate(fileId, 255));
                order.setPaymentProofObject(null);
                notifier.proofReceived(order.getId(), fileId);
                return Optional.of(order);
            }
        }
        Optional<Order> found = orderRepository.findFirstByTelegramChatIdAndStatusOrderByPaidMarkedAtDesc(
                chatId, OrderStatus.PAYMENT_SUBMITTED);
        if (found.isEmpty())
            return Optional.empty();
        Order order = lockById(found.get().getId());
        if (order.getStatus() != OrderStatus.PAYMENT_SUBMITTED)
            return Optional.empty();
        order.setPaymentProofFileId(truncate(fileId, 255));
        notifier.proofReceived(order.getId(), fileId);
        return Optional.of(order);
    }

    // ------------------------------------------------------------------ helpers

    private void cancel(Order order) {
        order.transitionTo(OrderStatus.CANCELLED);
        order.setCancelledAt(clock.instant());
        releaseStock(order);
    }

    private void releaseStock(Order order) {
        for (OrderItem item : order.getItems()) {
            if (item.getVariantId() != null && variantRepository != null) {
                variantRepository.releaseStock(item.getVariantId(), item.getStockUnits());
            }
            if (item.getProductId() != null) {
                productRepository.releaseStock(item.getProductId(), item.getStockUnits());
            }
        }
        log.info("Released stock of order {} ({})", order.getOrderNumber(), order.getStatus());
    }

    private void requirePendingForClient(Order order) {
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATUS",
                    "Only orders awaiting payment can be cancelled",
                    Map.of("status", order.getStatus().name()));
        }
    }

    static void requireLinkedChat(Order order, long chatId) {
        if (order.getTelegramChatId() == null || order.getTelegramChatId() != chatId) {
            throw new ApiException(HttpStatus.FORBIDDEN, "NOT_LINKED_CHAT",
                    "This order is linked to another Telegram account");
        }
    }

    private Order lockById(long id) {
        return orderRepository.findByIdForUpdate(id).orElseThrow(() -> ApiException.notFound("Order"));
    }

    private Order lockByNumber(String number) {
        return orderRepository.findByOrderNumberForUpdate(number).orElseThrow(() -> ApiException.notFound("Order"));
    }

    private static String truncate(String s, int max) {
        if (s == null)
            return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}
