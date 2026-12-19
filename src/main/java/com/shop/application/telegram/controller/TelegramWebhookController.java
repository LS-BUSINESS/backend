package com.shop.application.telegram.controller;

import com.shop.application.telegram.service.TelegramUpdateHandler;

import com.fasterxml.jackson.databind.JsonNode;
import com.shop.common.Tokens;
import com.shop.config.AppProperties;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Production entry point for Telegram updates (setWebhook with secret_token). */
@Slf4j
@Hidden
@RestController
@RequiredArgsConstructor
public class TelegramWebhookController {

    private final TelegramUpdateHandler handler;
    private final AppProperties props;

    @PostMapping("/api/telegram/webhook")
    public ResponseEntity<String> webhook(
            @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String secret,
            @RequestBody JsonNode update) {
        String expected = props.getTelegram().getWebhookSecret();
        if (expected == null || expected.isBlank() || !Tokens.safeEquals(expected, secret)) {
            log.warn("Rejected Telegram webhook call with a wrong secret token");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("unauthorized");
        }
        if (!props.getTelegram().isEnabled()) {
            return ResponseEntity.ok("disabled");
        }
        // handle() never throws; always answer 200 so Telegram does not retry forever
        handler.handle(update);
        return ResponseEntity.ok("ok");
    }
}
