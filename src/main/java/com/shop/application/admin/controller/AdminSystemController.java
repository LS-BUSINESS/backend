package com.shop.application.admin.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.shop.config.AppProperties;
import com.shop.application.payment.service.KhqrService;
import com.shop.application.telegram.service.TelegramApi;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Optional;

/** Settings page: Telegram bot + KHQR status. */
@Tag(name = "Admin system")
@RestController
@RequiredArgsConstructor
public class AdminSystemController {

        private final TelegramApi telegramApi;
        private final AppProperties props;
        private final KhqrService khqrService;

        public record BotStatus(
                        boolean enabled,
                        String mode,
                        String configuredUsername,
                        boolean tokenValid,
                        String botUsername,
                        boolean webhookOk,
                        String webhookUrl,
                        int pendingUpdateCount,
                        String lastErrorMessage,
                        Instant lastErrorDate,
                        int ownerChatCount,
                        String khqrMode,
                        String status) {
        }

        @Operation(summary = "Telegram bot status (webhook OK / error) and KHQR configuration")
        @GetMapping("/api/admin/telegram/status")
        public BotStatus telegramStatus() {
                var cfg = props.getTelegram();
                String khqrMode = props.getKhqr().isDynamicConfigured() ? "DYNAMIC"
                                : (khqrService.hasStaticImage() ? "STATIC" : "NONE");
                if (!telegramApi.hasToken()) {
                        return new BotStatus(false, cfg.getMode(), cfg.username(), false, null, false, null, 0,
                                        "TELEGRAM_BOT_TOKEN is not set", null, cfg.ownerIds().size(), khqrMode,
                                        "DISABLED");
                }
                Optional<JsonNode> me = telegramApi.getMe();
                Optional<JsonNode> hook = telegramApi.getWebhookInfo();
                String webhookUrl = hook.map(h -> h.path("url").asText("")).orElse("");
                String lastError = hook.map(h -> h.path("last_error_message").asText(null)).orElse(null);
                long lastErrorDate = hook.map(h -> h.path("last_error_date").asLong(0)).orElse(0L);
                int pending = hook.map(h -> h.path("pending_update_count").asInt(0)).orElse(0);
                boolean webhookMode = "webhook".equalsIgnoreCase(cfg.getMode());
                boolean recentError = lastErrorDate > 0 && Instant.ofEpochSecond(lastErrorDate)
                                .isAfter(Instant.now().minusSeconds(3600));
                boolean webhookOk = webhookMode
                                ? !webhookUrl.isBlank() && webhookUrl.equals(cfg.getWebhookUrl()) && !recentError
                                : webhookUrl.isBlank();
                String status = me.isEmpty() ? "ERROR" : (webhookOk ? "OK" : "WARNING");
                return new BotStatus(cfg.isEnabled(), cfg.getMode(), cfg.username(), me.isPresent(),
                                me.map(m -> m.path("username").asText()).orElse(null), webhookOk, webhookUrl, pending,
                                lastError,
                                lastErrorDate > 0 ? Instant.ofEpochSecond(lastErrorDate) : null, cfg.ownerIds().size(),
                                khqrMode,
                                status);
        }
}
