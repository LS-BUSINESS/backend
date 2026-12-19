package com.shop.application.order.service;

import com.shop.application.order.entity.Order;
import com.shop.application.order.entity.OrderItem;
import com.shop.application.order.entity.OrderStatus;
import com.shop.application.order.repository.OrderRepository;

import com.shop.common.ApiException;
import com.shop.config.AppProperties;
import com.shop.application.product.repository.ProductRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderStatusTransitionTest {

    private static final Instant NOW = Instant.parse("2026-06-01T05:00:00Z");

    @ParameterizedTest(name = "{0} -> {1} allowed={2}")
    @CsvSource({
            "PENDING, PAYMENT_SUBMITTED, true",
            "PENDING, ABANDONED, true",
            "PENDING, CANCELLED, true",
            "PENDING, SUCCESS, true",
            "PENDING, COMPLETED, false",
            "PAYMENT_SUBMITTED, SUCCESS, true",
            "PAYMENT_SUBMITTED, PENDING, true",
            "PAYMENT_SUBMITTED, CANCELLED, true",
            "PAYMENT_SUBMITTED, ABANDONED, false",
            "SUCCESS, COMPLETED, true",
            "SUCCESS, PENDING, false",
            "SUCCESS, CANCELLED, false",
            "COMPLETED, PENDING, false",
            "ABANDONED, PENDING, false",
            "ABANDONED, PAYMENT_SUBMITTED, false",
            "CANCELLED, PENDING, false"
    })
    void stateMachine(OrderStatus from, OrderStatus to, boolean allowed) {
        assertThat(from.canTransitionTo(to)).isEqualTo(allowed);
    }

    private OrderRepository orders;
    private ProductRepository products;
    private OrderNotifier notifier;
    private OrderPaymentService service;

    @BeforeEach
    void setUp() {
        orders = mock(OrderRepository.class);
        products = mock(ProductRepository.class);
        notifier = mock(OrderNotifier.class);
        service = new OrderPaymentService(orders, products, notifier, new AppProperties(),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private Order order(OrderStatus status, Long chatId, Instant expiresAt) {
        Order o = new Order();
        o.setId(7L);
        o.setOrderNumber("LSB-ABC234");
        o.setAccessToken("access-token");
        o.setTelegramStartToken("start-token");
        o.setStatus(status);
        o.setTelegramChatId(chatId);
        o.setExpiresAt(expiresAt);
        o.setTotal(new BigDecimal("31.80"));
        OrderItem item = new OrderItem();
        item.setProductId(3L);
        item.setProductName("Essence");
        item.setQty(2);
        item.setStockUnits(2);
        item.setUnitPrice(new BigDecimal("15.90"));
        item.setSubtotal(new BigDecimal("31.80"));
        o.addItem(item);
        when(orders.findByIdForUpdate(7L)).thenReturn(Optional.of(o));
        when(orders.findByOrderNumberForUpdate("LSB-ABC234")).thenReturn(Optional.of(o));
        return o;
    }

    @Test
    void markPaidMovesPendingToSubmitted() {
        Order o = order(OrderStatus.PENDING, 555L, NOW.plusSeconds(600));
        o.setPaymentProofFileId("proof-file-1");
        service.markPaid("LSB-ABC234", 555L);
        assertThat(o.getStatus()).isEqualTo(OrderStatus.PAYMENT_SUBMITTED);
        assertThat(o.getPaidMarkedAt()).isEqualTo(NOW);
        verify(notifier).paymentSubmitted(7L);
    }

    @Test
    void markPaidRequiresReceiptForStaticPayment() {
        Order o = order(OrderStatus.PENDING, 555L, NOW.plusSeconds(600));
        assertThatThrownBy(() -> service.markPaid("LSB-ABC234", 555L)).extracting("code").isEqualTo("PROOF_REQUIRED");
        assertThat(o.getStatus()).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    void markPaidOnlyFromTheLinkedChat() {
        Order o = order(OrderStatus.PENDING, 555L, NOW.plusSeconds(600));
        assertThatThrownBy(() -> service.markPaid("LSB-ABC234", 999L)).extracting("code").isEqualTo("NOT_LINKED_CHAT");
        assertThat(o.getStatus()).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    void markPaidRefusedWhenExpired() {
        order(OrderStatus.PENDING, 555L, NOW.minusSeconds(1));
        assertThatThrownBy(() -> service.markPaid("LSB-ABC234", 555L)).extracting("code").isEqualTo("ORDER_EXPIRED");
    }

    @Test
    void markPaidTwiceIsRefused() {
        order(OrderStatus.PAYMENT_SUBMITTED, 555L, NOW.plusSeconds(600));
        assertThatThrownBy(() -> service.markPaid("LSB-ABC234", 555L)).extracting("code").isEqualTo("INVALID_STATUS");
    }

    @Test
    void confirmMovesSubmittedToSuccess() {
        Order o = order(OrderStatus.PAYMENT_SUBMITTED, 555L, NOW.plusSeconds(600));
        service.confirm(7L, "Owner");
        assertThat(o.getStatus()).isEqualTo(OrderStatus.SUCCESS);
        assertThat(o.getConfirmedAt()).isEqualTo(NOW);
        assertThat(o.getConfirmedBy()).isEqualTo("Owner");
        verify(notifier).confirmed(7L, "Owner");
    }

    @Test
    void confirmCannotSkipPaymentSubmission() {
        order(OrderStatus.PENDING, 555L, NOW.plusSeconds(600));
        assertThatThrownBy(() -> service.confirm(7L, "Owner")).isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("INVALID_STATUS");
    }

    @Test
    void rejectReturnsToPendingWithFifteenMoreMinutes() {
        Order o = order(OrderStatus.PAYMENT_SUBMITTED, 555L, NOW.minusSeconds(60));
        o.setPaidMarkedAt(NOW.minusSeconds(120));
        service.reject(7L, "Owner");
        assertThat(o.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(o.getExpiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
        assertThat(o.getRejectCount()).isEqualTo(1);
        assertThat(o.getPaidMarkedAt()).isNull();
        verify(notifier).rejected(7L, "Owner");
    }

    @Test
    void completeOnlyAfterSuccess() {
        Order o = order(OrderStatus.SUCCESS, 555L, NOW);
        service.complete(7L, "admin");
        assertThat(o.getStatus()).isEqualTo(OrderStatus.COMPLETED);
        assertThat(o.getCompletedAt()).isEqualTo(NOW);
    }

    @Test
    void expireAbandonsPendingAndReleasesStock() {
        Order o = order(OrderStatus.PENDING, null, NOW.minusSeconds(5));
        assertThat(service.expire(7L)).isTrue();
        assertThat(o.getStatus()).isEqualTo(OrderStatus.ABANDONED);
        verify(products).releaseStock(3L, 2);
        verify(notifier).expired(7L);
    }

    @Test
    void submittedOrdersAreNeverAutoAbandoned() {
        Order o = order(OrderStatus.PAYMENT_SUBMITTED, 555L, NOW.minusSeconds(3600));
        assertThat(service.expire(7L)).isFalse();
        assertThat(o.getStatus()).isEqualTo(OrderStatus.PAYMENT_SUBMITTED);
        verify(products, never()).releaseStock(anyLong(), anyInt());
    }

    @Test
    void clientCancelOnlyWhilePendingAndWithToken() {
        Order o = order(OrderStatus.PENDING, null, NOW.plusSeconds(600));
        assertThatThrownBy(() -> service.cancelByClientWeb("LSB-ABC234", "wrong")).extracting("code")
                .isEqualTo("NOT_FOUND");
        service.cancelByClientWeb("LSB-ABC234", "access-token");
        assertThat(o.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        verify(products).releaseStock(3L, 2);

        Order submitted = order(OrderStatus.PAYMENT_SUBMITTED, null, NOW.plusSeconds(600));
        assertThatThrownBy(() -> service.cancelByClientWeb("LSB-ABC234", "access-token"))
                .extracting("code").isEqualTo("INVALID_STATUS");
        assertThat(submitted.getStatus()).isEqualTo(OrderStatus.PAYMENT_SUBMITTED);
    }

    @Test
    void adminCanCancelSubmittedOrder() {
        Order o = order(OrderStatus.PAYMENT_SUBMITTED, 555L, NOW.plusSeconds(600));
        service.cancelByAdmin(7L, "admin");
        assertThat(o.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        verify(notifier).cancelled(7L, "admin", false);
    }

    @Test
    void linkTelegramOnlyForTheFirstChat() {
        Order o = order(OrderStatus.PENDING, null, NOW.plusSeconds(600));
        when(orders.findByStartTokenForUpdate("start-token")).thenReturn(Optional.of(o));

        var first = service.linkTelegram("start-token", 111L, "alice");
        assertThat(first.outcome()).isEqualTo(OrderPaymentService.LinkOutcome.PENDING);
        assertThat(o.getTelegramChatId()).isEqualTo(111L);

        var other = service.linkTelegram("start-token", 222L, "mallory");
        assertThat(other.outcome()).isEqualTo(OrderPaymentService.LinkOutcome.LINKED_TO_OTHER);
        assertThat(o.getTelegramChatId()).isEqualTo(111L);
        assertThat(o.getTelegramUsername()).isEqualTo("alice");

        assertThat(service.linkTelegram("bad token!", 111L, "x").outcome())
                .isEqualTo(OrderPaymentService.LinkOutcome.NOT_FOUND);
    }
}
