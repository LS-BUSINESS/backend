package com.shop.application.order.dto;

import com.shop.application.order.entity.Order;
import com.shop.application.order.entity.OrderItem;
import com.shop.application.order.entity.OrderStatus;
import com.shop.application.order.entity.SellingMode;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.shop.application.order.dto.PricingDtos.CartItemRequest;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class OrderDtos {

    private OrderDtos() {
    }

    public record CreateOrderRequest(
            @NotNull SellingMode mode,
            @NotBlank @Size(min = 2, max = 100) String customerName,
            @NotBlank @Pattern(regexp = "^\\+?[0-9 ()-]{8,20}$", message = "Invalid phone number") String phone,
            @Size(max = 500) String note,
            @NotEmpty @Size(max = 100) List<@Valid CartItemRequest> items) {
    }

    public record CreateOrderResponse(String orderNumber, String accessToken, BigDecimal total, Instant expiresAt,
                                      String telegramDeepLink) {
    }

    public record ItemDto(Long productId, String productName, int qty, int unitsPerBox, BigDecimal unitPrice,
                          BigDecimal subtotal) {
        public static ItemDto of(OrderItem i) {
            return new ItemDto(i.getProductId(), i.getProductName(), i.getQty(), i.getUnitsPerBox(),
                    i.getUnitPrice(), i.getSubtotal());
        }
    }

    /** Everything the payment page, the order page and the virtual card need. */
    public record PublicOrderDto(
            String orderNumber,
            OrderStatus status,
            SellingMode mode,
            String customerName,
            String phone,
            String note,
            List<ItemDto> items,
            int itemCount,
            BigDecimal subtotal,
            BigDecimal discount,
            BigDecimal total,
            Instant createdAt,
            Instant expiresAt,
            Instant paidMarkedAt,
            Instant confirmedAt,
            Instant completedAt,
            String telegramDeepLink,
            boolean telegramLinked,
            String trackingUrl,
            String shopName,
            Instant serverTime) {
    }

    /** Light response for polling every few seconds. */
    public record OrderStatusDto(String orderNumber, OrderStatus status, Instant expiresAt, Instant paidMarkedAt,
                                 Instant confirmedAt, boolean telegramLinked, Instant serverTime) {
    }

    public record AdminOrderSummary(
            long id,
            String orderNumber,
            SellingMode mode,
            OrderStatus status,
            String customerName,
            String phone,
            String telegramUsername,
            int itemCount,
            BigDecimal total,
            int rejectCount,
            boolean hasProof,
            Instant createdAt,
            Instant expiresAt,
            Instant paidMarkedAt,
            Instant confirmedAt,
            String confirmedBy,
            String paidVia) {

        public static AdminOrderSummary of(Order o) {
            return new AdminOrderSummary(o.getId(), o.getOrderNumber(), o.getMode(), o.getStatus(),
                    o.getCustomerName(), o.getPhone(), o.getTelegramUsername(), o.itemCount(), o.getTotal(),
                    o.getRejectCount(), o.hasProof(), o.getCreatedAt(), o.getExpiresAt(),
                    o.getPaidMarkedAt(), o.getConfirmedAt(), o.getConfirmedBy(), o.getPaidVia());
        }
    }

    public record AdminOrderDetail(
            long id,
            String orderNumber,
            SellingMode mode,
            OrderStatus status,
            String customerName,
            String phone,
            String note,
            Long telegramChatId,
            String telegramUsername,
            List<ItemDto> items,
            int itemCount,
            BigDecimal subtotal,
            BigDecimal discount,
            BigDecimal total,
            boolean hasProof,
            int rejectCount,
            Instant createdAt,
            Instant expiresAt,
            Instant paidMarkedAt,
            Instant confirmedAt,
            String confirmedBy,
            Instant acceptedAt,
            String acceptedBy,
            Instant cancelledAt,
            Instant completedAt,
            String trackingUrl,
            String paidVia,
            String bakongHash,
            BigDecimal paidAmount,
            String paidFromAccount) {
    }
}
