package com.shop.application.stats.controller;

import com.shop.application.stats.service.ExportService;
import com.shop.application.stats.service.StatsService;

import com.shop.common.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.LocalDate;

@Tag(name = "Admin statistics")
@RestController
@RequiredArgsConstructor
public class StatsController {

    private final StatsService statsService;
    private final ExportService exportService;

    @Operation(summary = "KPIs, daily series by status, retail vs wholesale and top 10 products")
    @GetMapping("/api/admin/stats")
    public StatsService.Stats stats(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return statsService.stats(from, to);
    }

    @Operation(summary = "Export orders as CSV or XLSX")
    @GetMapping("/api/admin/export")
    public ResponseEntity<byte[]> export(
            @RequestParam(defaultValue = "orders") String type,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "csv") String format) throws IOException {
        if (!"orders".equals(type)) {
            throw ApiException.badRequest("UNSUPPORTED_EXPORT", "Only type=orders is supported");
        }
        if (to.isBefore(from)) throw ApiException.badRequest("INVALID_RANGE", "'to' must not be before 'from'");
        var file = exportService.exportOrders(from, to, format);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.filename()).build().toString())
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.bytes());
    }
}
