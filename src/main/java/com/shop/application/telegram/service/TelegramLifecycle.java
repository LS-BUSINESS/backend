package com.shop.application.telegram.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.shop.config.AppProperties;
import com.shop.application.settings.dto.SettingField;
import com.shop.application.settings.dto.SettingsChangedEvent;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Starts the bot when the application is ready:
 * <ul>
 *   <li>webhook mode (prod): setWebhook(TELEGRAM_WEBHOOK_URL, TELEGRAM_WEBHOOK_SECRET)</li>
 *   <li>polling mode (dev): deleteWebhook + a background long-polling loop</li>
 * </ul>
 * and registers the command menu for clients and owners.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TelegramLifecycle {

    private final TelegramApi api;
    private final TelegramUpdateHandler handler;
    private final AppProperties props;

    private volatile boolean running;
    private Thread poller;

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        var cfg = props.getTelegram();
        if (!cfg.isEnabled()) {
            log.info("Telegram bot disabled (TELEGRAM_BOT_TOKEN empty or mode=disabled)");
            return;
        }
        Thread setup = new Thread(this::setup, "telegram-setup");
        setup.setDaemon(true);
        setup.start();
    }

    @EventListener(SettingsChangedEvent.class)
    public void onSettingsChanged(SettingsChangedEvent event) {
        boolean relevant = event.fields().stream().anyMatch(f -> f.section() == SettingField.Section.TELEGRAM);
        if (!relevant) return;
        log.info("Telegram settings changed via MOP: reloading bot");
        stop();
        start();
    }

    private void setup() {
        var cfg = props.getTelegram();
        api.getMe().ifPresentOrElse(
                me -> {
                    String actual = me.path("username").asText();
                    log.info("Telegram bot connected: @{}", actual);
                    if (!actual.equalsIgnoreCase(cfg.username())) {
                        log.warn("TELEGRAM_BOT_USERNAME ({}) does not match the token's bot (@{}): deep links will"
                                + " open the wrong bot", cfg.username(), actual);
                    }
                },
                () -> log.error("Telegram getMe failed: check TELEGRAM_BOT_TOKEN"));
        registerCommands();

        if ("webhook".equalsIgnoreCase(cfg.getMode())) {
            if (cfg.getWebhookUrl() == null || cfg.getWebhookUrl().isBlank()
                    || cfg.getWebhookSecret() == null || cfg.getWebhookSecret().isBlank()) {
                log.error("Webhook mode needs TELEGRAM_WEBHOOK_URL and TELEGRAM_WEBHOOK_SECRET");
                return;
            }
            if (api.setWebhook(cfg.getWebhookUrl(), cfg.getWebhookSecret())) {
                log.info("Telegram webhook set to {}", cfg.getWebhookUrl());
            } else {
                log.error("setWebhook failed for {}", cfg.getWebhookUrl());
            }
        } else {
            api.deleteWebhook();
            startPolling();
        }
    }

    private void registerCommands() {
        List<Map<String, String>> clientCommands = List.of(
                Map.of("command", "status", "description", "ស្ថានភាពការបញ្ជាទិញ / Order status"));
        api.setMyCommands(clientCommands, Map.of("type", "default"));
        api.setMyCommands(clientCommands, Map.of("type", "all_private_chats"));

        List<Map<String, String>> ownerCommands = List.of(
                Map.of("command", "pending", "description", "Orders awaiting confirmation"),
                Map.of("command", "deliveries", "description", "Paid orders to deliver"),
                Map.of("command", "today", "description", "Today's sales summary"),
                Map.of("command", "admin", "description", "Get signed admin login link"),
                Map.of("command", "logoutall", "description", "Force logout all admin sessions"),
                Map.of("command", "blocked", "description", "List blocked admin IPs"),
                Map.of("command", "unblock", "description", "Unblock an admin IP (/unblock <ip>)"),
                Map.of("command", "status", "description", "Latest order status"));
        var owners = props.getTelegram().ownerIds();
        for (Long owner : owners) {
            api.setMyCommands(ownerCommands, Map.of("type", "chat", "chat_id", owner));
        }
        log.info("Registered Telegram commands: client=/status, owners={} ({} commands)", owners, ownerCommands.size());
    }

    private synchronized void startPolling() {
        if (running) return;
        running = true;
        poller = new Thread(this::pollLoop, "telegram-poller");
        poller.setDaemon(true);
        poller.start();
        log.info("Telegram long polling started");
    }

    private void pollLoop() {
        long offset = 0;
        while (running) {
            try {
                var result = api.getUpdates(offset, 25);
                if (result.isEmpty()) {
                    Thread.sleep(3000);
                    continue;
                }
                for (JsonNode update : result.get()) {
                    offset = Math.max(offset, update.path("update_id").asLong() + 1);
                    handler.handle(update);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                log.warn("Telegram polling error: {}", e.getMessage());
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (poller != null) poller.interrupt();
    }
}
