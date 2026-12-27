package com.shop.application.order.controller;

import com.shop.application.order.entity.OrderStatus;
import com.shop.application.order.entity.SellingMode;
import com.shop.application.order.service.AdminOrderService;
import com.shop.application.order.service.OrderPaymentService;

import java.time.LocalDate;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.shop.common.ApiException;
import com.shop.common.PageResponse;
import com.shop.application.order.dto.OrderDtos.AdminOrderDetail;
import com.shop.application.order.dto.OrderDtos.AdminOrderSummary;
import com.shop.config.security.AdminPrincipal;
import com.shop.application.storage.service.StorageService;
import com.shop.application.telegram.service.TelegramApi;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

/** Admin order actions share OrderPaymentService with the Telegram buttons. */
@Tag(name = "Admin orders")
@RestController
@RequestMapping("/api/admin/orders")
@RequiredArgsConstructor
public class AdminOrderController {

    private final AdminOrderService adminOrderService;
    private final OrderPaymentService paymentService;
    private final TelegramApi telegramApi;
    private final StorageService storage;

    @GetMapping
    public PageResponse<AdminOrderSummary> list(
            @RequestParam(required = false) List<OrderStatus> status,
            @RequestParam(required = false) SellingMode mode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "newest") String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return adminOrderService.search(new AdminOrderService.Filter(status, mode, from, to, search), page, size, sort);
    }

    @GetMapping("/{id}")
    public AdminOrderDetail detail(@PathVariable long id) {
        return adminOrderService.detail(id);
    }

    @Operation(summary = "Payment screenshot sent by the client in Telegram (from MinIO or Telegram)")
    @GetMapping("/{id}/proof")
    public ResponseEntity<byte[]> proof(@PathVariable long id) {
        AdminOrderService.ProofRef ref = adminOrderService.proofRef(id);
        byte[] bytes = null;
        if (ref.objectKey() != null && !ref.objectKey().isBlank()) {
            bytes = storage.getBytes(ref.objectKey()).orElse(null);
        }
        if (bytes == null && ref.telegramFileId() != null && !ref.telegramFileId().isBlank()) {
            bytes = telegramApi.downloadFile(ref.telegramFileId()).orElse(null);
        }
        if (bytes == null) {
            throw ApiException.notFound("Payment screenshot");
        }
        return ResponseEntity.ok()
                .contentType(guessType(bytes))
                .cacheControl(CacheControl.noStore())
                .body(bytes);
    }

    @PostMapping("/{id}/confirm")
    public AdminOrderDetail confirm(@PathVariable long id, @AuthenticationPrincipal AdminPrincipal admin) {
        paymentService.confirm(id, admin.actorLabel());
        return adminOrderService.detail(id);
    }

    @PostMapping("/{id}/reject")
    public AdminOrderDetail reject(@PathVariable long id, @AuthenticationPrincipal AdminPrincipal admin) {
        paymentService.reject(id, admin.actorLabel());
        return adminOrderService.detail(id);
    }

    @PostMapping("/{id}/accept")
    public AdminOrderDetail accept(@PathVariable long id, @AuthenticationPrincipal AdminPrincipal admin) {
        paymentService.accept(id, admin.actorLabel());
        return adminOrderService.detail(id);
    }

    @PostMapping("/{id}/complete")
    public AdminOrderDetail complete(@PathVariable long id, @AuthenticationPrincipal AdminPrincipal admin) {
        paymentService.complete(id, admin.actorLabel());
        return adminOrderService.detail(id);
    }

    @PostMapping("/{id}/cancel")
    public AdminOrderDetail cancel(@PathVariable long id, @AuthenticationPrincipal AdminPrincipal admin) {
        paymentService.cancelByAdmin(id, admin.actorLabel());
        return adminOrderService.detail(id);
    }

    private static MediaType guessType(byte[] b) {
        if (b.length > 3 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return MediaType.IMAGE_PNG;
        }
        if (b.length > 11 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return MediaType.parseMediaType("image/webp");
        }
        return MediaType.IMAGE_JPEG;
    }
}
