package com.shop.application.order.service;

import com.shop.application.order.entity.Order;
import com.shop.application.order.entity.OrderItem;
import com.shop.application.order.entity.OrderStatus;
import com.shop.application.order.repository.OrderRepository;

import com.shop.common.ApiException;
import com.shop.common.Tokens;
import com.shop.config.AppProperties;
import com.shop.application.order.dto.OrderDtos.CreateOrderRequest;
import com.shop.application.order.dto.OrderDtos.CreateOrderResponse;
import com.shop.application.order.dto.OrderDtos.ItemDto;
import com.shop.application.order.dto.OrderDtos.OrderStatusDto;
import com.shop.application.order.dto.OrderDtos.PublicOrderDto;
import com.shop.application.order.dto.PricingDtos.CartQuote;
import com.shop.application.order.dto.PricingDtos.PricedLine;
import com.shop.application.product.repository.ProductRepository;
import com.shop.application.product.repository.ProductVariantRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Public (client) order flow: create, read with access token, poll status. */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final ProductVariantRepository variantRepository;
    private final PricingService pricingService;
    private final AppProperties props;
    private final Clock clock;

    /**
     * Re-validates prices, stock, MOQ and minimum order on the server, reserves stock atomically
     * and creates a PENDING order that expires after ORDER_TTL_MINUTES (30 by default).
     */
    @Transactional
    public CreateOrderResponse create(CreateOrderRequest req) {
        CartQuote quote = pricingService.quote(req.mode(), req.items());
        if (!quote.valid()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "CART_INVALID",
                    "Some items in your cart need attention", Map.of("quote", quote));
        }

        // Reserve in deterministic id order to avoid deadlocks between concurrent orders
        List<PricedLine> lines = quote.items().stream()
                .sorted(Comparator.comparingLong(PricedLine::productId)
                        .thenComparing(l -> l.variantId() == null ? 0L : l.variantId()))
                .toList();
        for (PricedLine line : lines) {
            String displayName = line.variantName() != null ? line.name() + " (" + line.variantName() + ")" : line.name();
            if (line.variantId() != null) {
                if (variantRepository.reserveStock(line.variantId(), line.stockUnits()) == 0) {
                    throw new ApiException(HttpStatus.CONFLICT, "OUT_OF_STOCK",
                            displayName + " just went out of stock, please update your cart",
                            Map.of("productId", line.productId(), "variantId", line.variantId()));
                }
            }
            if (productRepository.reserveStock(line.productId(), line.stockUnits()) == 0) {
                throw new ApiException(HttpStatus.CONFLICT, "OUT_OF_STOCK",
                        displayName + " just went out of stock, please update your cart",
                        Map.of("productId", line.productId()));
            }
        }

        Instant now = clock.instant();
        Order order = new Order();
        order.setOrderNumber(newOrderNumber());
        order.setAccessToken(Tokens.urlSafe(32));
        order.setTelegramStartToken(Tokens.urlSafe(32));
        order.setMode(req.mode());
        order.setCustomerName(req.customerName().trim());
        order.setPhone(req.phone().replaceAll("\\s+", " ").trim());
        order.setNote(req.note() == null || req.note().isBlank() ? null : req.note().trim());
        order.setStatus(OrderStatus.PENDING);
        order.setSubtotal(quote.subtotal());
        order.setDiscount(quote.discount());
        order.setTotal(quote.total());
        order.setCreatedAt(now);
        order.setUpdatedAt(now);
        order.setExpiresAt(now.plus(Duration.ofMinutes(props.getOrder().getTtlMinutes())));
        for (PricedLine line : quote.items()) {
            OrderItem item = new OrderItem();
            item.setProductId(line.productId());
            item.setVariantId(line.variantId());
            item.setVariantName(line.variantName());
            item.setProductName(line.variantName() != null
                    ? line.name() + " (" + line.variantName() + ")"
                    : line.name());
            item.setUnitsPerBox(line.unitsPerBox());
            item.setQty(line.qty());
            item.setStockUnits(line.stockUnits());
            item.setUnitPrice(line.unitPrice());
            item.setSubtotal(line.lineTotal());
            order.addItem(item);
        }
        orderRepository.save(order);
        log.info("Order {} created: {} {} items, total ${}", order.getOrderNumber(), order.getMode(),
                order.itemCount(), order.getTotal());
        return new CreateOrderResponse(order.getOrderNumber(), order.getAccessToken(), order.getTotal(),
                order.getExpiresAt(), deepLink(order));
    }

    @Transactional(readOnly = true)
    public PublicOrderDto get(String orderNumber, String accessToken) {
        Order o = orderRepository.findWithItemsByOrderNumber(orderNumber)
                .filter(x -> Tokens.safeEquals(x.getAccessToken(), accessToken))
                .orElseThrow(() -> ApiException.notFound("Order"));
        return toPublic(o);
    }

    @Transactional(readOnly = true)
    public OrderStatusDto status(String orderNumber, String accessToken) {
        Order o = orderRepository.findByOrderNumber(orderNumber)
                .filter(x -> Tokens.safeEquals(x.getAccessToken(), accessToken))
                .orElseThrow(() -> ApiException.notFound("Order"));
        return new OrderStatusDto(o.getOrderNumber(), effectiveStatus(o), o.getExpiresAt(), o.getPaidMarkedAt(),
                o.getConfirmedAt(), o.getTelegramChatId() != null, clock.instant());
    }

    public PublicOrderDto toPublic(Order o) {
        OrderStatus status = effectiveStatus(o);
        boolean awaiting = status == OrderStatus.PENDING || status == OrderStatus.PAYMENT_SUBMITTED;
        return new PublicOrderDto(o.getOrderNumber(), status, o.getMode(), o.getCustomerName(), o.getPhone(),
                o.getNote(), o.getItems().stream().map(ItemDto::of).toList(), o.itemCount(), o.getSubtotal(),
                o.getDiscount(), o.getTotal(), o.getCreatedAt(), o.getExpiresAt(), o.getPaidMarkedAt(),
                o.getConfirmedAt(), o.getCompletedAt(), awaiting ? deepLink(o) : null,
                o.getTelegramChatId() != null, trackingUrl(o), props.getShopName(), clock.instant());
    }

    /** A PENDING order past its expiry is shown as ABANDONED even before the scheduler runs. */
    private OrderStatus effectiveStatus(Order o) {
        return o.isExpired(clock.instant()) ? OrderStatus.ABANDONED : o.getStatus();
    }

    public String deepLink(Order o) {
        String bot = props.getTelegram().username();
        return bot.isBlank() ? null : "https://t.me/" + bot + "?start=" + o.getTelegramStartToken();
    }

    public String trackingUrl(Order o) {
        return props.site() + "/order/" + o.getOrderNumber() + "?t=" + o.getAccessToken();
    }

    private String newOrderNumber() {
        String prefix = props.getOrderPrefix() == null || props.getOrderPrefix().isBlank()
                ? "ORD" : props.getOrderPrefix().trim().toUpperCase();
        for (int attempt = 0; attempt < 10; attempt++) {
            String candidate = prefix + "-" + Tokens.code(6);
            if (!orderRepository.existsByOrderNumber(candidate)) return candidate;
        }
        return prefix + "-" + Tokens.code(10);
    }
}
