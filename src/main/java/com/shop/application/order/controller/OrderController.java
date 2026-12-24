package com.shop.application.order.controller;

import com.shop.application.order.service.OrderPaymentService;
import com.shop.application.order.service.OrderService;
import com.shop.application.order.service.PricingService;

import com.shop.common.ApiException;
import com.shop.common.ClientIp;
import com.shop.config.AppProperties;
import com.shop.application.order.dto.OrderDtos.CreateOrderRequest;
import com.shop.application.order.dto.OrderDtos.CreateOrderResponse;
import com.shop.application.order.dto.OrderDtos.OrderStatusDto;
import com.shop.application.order.dto.OrderDtos.PublicOrderDto;
import com.shop.application.order.dto.PricingDtos.CartQuote;
import com.shop.application.order.dto.PricingDtos.PriceCheckRequest;
import com.shop.config.security.RateLimitService;
import com.shop.config.security.RateLimitService.Limit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Cart & orders (public)")
@RestController
@RequiredArgsConstructor
public class OrderController {

    private final PricingService pricingService;
    private final OrderService orderService;
    private final OrderPaymentService paymentService;
    private final RateLimitService rateLimit;
    private final AppProperties props;

    @Operation(summary = "Server-side prices: tier applied, MOQ / stock / minimum order errors, totals")
    @PostMapping("/api/cart/price-check")
    public CartQuote priceCheck(@Valid @RequestBody PriceCheckRequest req, HttpServletRequest http) {
        rateLimit.check(Limit.PRICE_CHECK, ClientIp.of(http));
        return pricingService.quote(req.mode(), req.items());
    }

    @Operation(summary = "Create a PENDING order (expires in 30 minutes)")
    @PostMapping("/api/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public CreateOrderResponse create(@Valid @RequestBody CreateOrderRequest req, HttpServletRequest http) {
        if (!props.isBuyEnabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PURCHASING_DISABLED",
                    "Purchasing is temporarily disabled by the store owner");
        }
        rateLimit.check(Limit.ORDER_CREATE, ClientIp.of(http));
        return orderService.create(req);
    }

    @GetMapping("/api/orders/{number}")
    public PublicOrderDto get(@PathVariable String number, @RequestParam("t") String token,
                              HttpServletRequest http) {
        rateLimit.check(Limit.ORDER_READ, ClientIp.of(http));
        return orderService.get(number, token);
    }

    @GetMapping("/api/orders/{number}/status")
    public OrderStatusDto status(@PathVariable String number, @RequestParam("t") String token,
                                 HttpServletRequest http) {
        rateLimit.check(Limit.ORDER_READ, ClientIp.of(http));
        return orderService.status(number, token);
    }

    @PostMapping("/api/orders/{number}/cancel")
    public OrderStatusDto cancel(@PathVariable String number, @RequestParam("t") String token,
                                 HttpServletRequest http) {
        rateLimit.check(Limit.ORDER_CREATE, ClientIp.of(http));
        paymentService.cancelByClientWeb(number, token);
        return orderService.status(number, token);
    }
}
