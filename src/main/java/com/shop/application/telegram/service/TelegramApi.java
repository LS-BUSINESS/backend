package com.shop.application.telegram.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.shop.common.CircuitBreaker;
import com.shop.common.CircuitBreakerRegistry;
import com.shop.config.AppProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Minimal Telegram Bot API client. Every call is defensive: errors are logged and reported as
 * empty results, never thrown, so the order flow can't crash because of Telegram.
 * Handles 429 (retry_after) and transient network errors with a short retry.
 */
@Slf4j
@Component
public class TelegramApi {

    private static final String BASE = "https://api.telegram.org";
    private static final long MAX_FILE_BYTES = 20L * 1024 * 1024;

    private final AppProperties props;
    private final ObjectMapper mapper;
    private final RestClient client;
    private final CircuitBreaker circuitBreaker;

    @Autowired
    public TelegramApi(AppProperties props, ObjectMapper mapper, CircuitBreakerRegistry registry) {
        this.props = props;
        this.mapper = mapper;
        this.circuitBreaker = registry.getOrCreate("telegram", 5, Duration.ofSeconds(30));
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        // long polling waits up to 25s on the server side
        factory.setReadTimeout(Duration.ofSeconds(40));
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    /** Convenience constructor for unit tests without a Spring registry. */
    public TelegramApi(AppProperties props, ObjectMapper mapper) {
        this(props, mapper, new CircuitBreakerRegistry(java.time.Clock.systemUTC()));
    }

    public boolean hasToken() {
        String t = props.getTelegram().getBotToken();
        return t != null && !t.isBlank();
    }

    // ------------------------------------------------------------------ high-level helpers

    public Optional<Long> sendMessage(long chatId, String html, Map<String, Object> keyboard) {
        return sendMessage(chatId, html, keyboard, null);
    }

    public Optional<Long> sendMessage(long chatId, String html, Map<String, Object> keyboard, Long replyTo) {
        Map<String, Object> p = params("chat_id", chatId, "text", html, "parse_mode", "HTML",
                "disable_web_page_preview", true, "reply_markup", keyboard);
        if (replyTo != null) p.put("reply_parameters", Map.of("message_id", replyTo, "allow_sending_without_reply", true));
        return call("sendMessage", p).map(r -> r.path("message_id").asLong());
    }

    public Optional<Long> sendPhoto(long chatId, byte[] png, String caption, Map<String, Object> keyboard) {
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("chat_id", String.valueOf(chatId));
        form.add("photo", new ByteArrayResource(png) {
            @Override
            public String getFilename() {
                return "payment-qr.png";
            }
        });
        form.add("caption", caption);
        form.add("parse_mode", "HTML");
        if (keyboard != null) form.add("reply_markup", json(keyboard));
        return callMultipart("sendPhoto", form).map(r -> r.path("message_id").asLong());
    }

    public Optional<Long> sendPhotoById(long chatId, String fileId, String caption, Long replyTo) {
        Map<String, Object> p = params("chat_id", chatId, "photo", fileId, "caption", caption, "parse_mode", "HTML");
        if (replyTo != null) p.put("reply_parameters", Map.of("message_id", replyTo, "allow_sending_without_reply", true));
        return call("sendPhoto", p).map(r -> r.path("message_id").asLong());
    }

    public Optional<Long> sendDocumentById(long chatId, String fileId, String caption, Long replyTo) {
        Map<String, Object> p = params("chat_id", chatId, "document", fileId, "caption", caption, "parse_mode", "HTML");
        if (replyTo != null) p.put("reply_parameters", Map.of("message_id", replyTo, "allow_sending_without_reply", true));
        return call("sendDocument", p).map(r -> r.path("message_id").asLong());
    }

    public boolean editMessageText(long chatId, long messageId, String html, Map<String, Object> keyboard) {
        return call("editMessageText", params("chat_id", chatId, "message_id", messageId, "text", html,
                "parse_mode", "HTML", "disable_web_page_preview", true,
                "reply_markup", keyboard == null ? Keyboard.none() : keyboard)).isPresent();
    }

    public boolean editMessageCaption(long chatId, long messageId, String html, Map<String, Object> keyboard) {
        return call("editMessageCaption", params("chat_id", chatId, "message_id", messageId, "caption", html,
                "parse_mode", "HTML", "reply_markup", keyboard == null ? Keyboard.none() : keyboard)).isPresent();
    }

    public void answerCallback(String callbackId, String text, boolean alert) {
        call("answerCallbackQuery", params("callback_query_id", callbackId, "text", text, "show_alert", alert));
    }

    public Optional<JsonNode> getMe() {
        return call("getMe", Map.of());
    }

    /** Verifies a candidate bot token (before saving from MOP) and returns its @username without @. */
    public Optional<String> verifyToken(String candidateToken) {
        if (candidateToken == null || candidateToken.isBlank()) return Optional.empty();
        String trimmed = candidateToken.trim();
        try {
            JsonNode node = client.post()
                    .uri(BASE + "/bot" + trimmed + "/getMe")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of())
                    .exchange((req, res) -> readTree(res.getBody()));
            if (node.path("ok").asBoolean(false)) {
                String username = node.path("result").path("username").asText("");
                return username.isBlank() ? Optional.empty() : Optional.of(username);
            }
            log.warn("Telegram verifyToken failed: {} {}", node.path("error_code").asInt(),
                    node.path("description").asText(""));
            return Optional.empty();
        } catch (Exception e) {
            log.warn("Telegram verifyToken error: {}", e.getMessage());
            return Optional.empty();
        }
    }

    public Optional<JsonNode> getWebhookInfo() {
        return call("getWebhookInfo", Map.of());
    }

    public boolean setWebhook(String url, String secret) {
        return call("setWebhook", params("url", url, "secret_token", secret,
                "allowed_updates", List.of("message", "callback_query"), "max_connections", 20)).isPresent();
    }

    public boolean deleteWebhook() {
        return call("deleteWebhook", params("drop_pending_updates", false)).isPresent();
    }

    public void setMyCommands(List<Map<String, String>> commands, Map<String, Object> scope) {
        Map<String, Object> p = params("commands", commands, "scope", scope);
        call("setMyCommands", p);
    }

    public void deleteMyCommands(Map<String, Object> scope) {
        call("deleteMyCommands", params("scope", scope));
    }

    /** Long polling (dev profile). Returns the array of updates (possibly empty). */
    public Optional<JsonNode> getUpdates(long offset, int timeoutSeconds) {
        return call("getUpdates", params("offset", offset, "timeout", timeoutSeconds,
                "allowed_updates", List.of("message", "callback_query")));
    }

    /** Downloads a file sent to the bot (e.g. a payment screenshot) by its file_id. */
    public Optional<byte[]> downloadFile(String fileId) {
        if (!hasToken() || fileId == null) return Optional.empty();
        Optional<JsonNode> file = call("getFile", params("file_id", fileId));
        if (file.isEmpty() || !file.get().hasNonNull("file_path")) return Optional.empty();
        if (file.get().path("file_size").asLong(0) > MAX_FILE_BYTES) return Optional.empty();
        try {
            byte[] bytes = client.get()
                    .uri(BASE + "/file/bot" + token() + "/" + file.get().get("file_path").asText())
                    .retrieve()
                    .body(byte[].class);
            return Optional.ofNullable(bytes);
        } catch (Exception e) {
            log.warn("Telegram file download failed: {}", e.getMessage());
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------------ low level

    /** Calls a Bot API method with a JSON body; returns "result" on success. */
    public Optional<JsonNode> call(String method, Map<String, Object> body) {
        if (!hasToken()) return Optional.empty();
        return execute(method, () -> client.post()
                .uri(BASE + "/bot" + token() + "/" + method)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange((req, res) -> readTree(res.getBody())));
    }

    private Optional<JsonNode> callMultipart(String method, MultiValueMap<String, Object> form) {
        if (!hasToken()) return Optional.empty();
        return execute(method, () -> client.post()
                .uri(BASE + "/bot" + token() + "/" + method)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(form)
                .exchange((req, res) -> readTree(res.getBody())));
    }

    private interface Request {
        JsonNode run() throws Exception;
    }

    private Optional<JsonNode> execute(String method, Request request) {
        if (!circuitBreaker.allowRequest()) {
            log.warn("Telegram {} skipped: circuit breaker is OPEN", method);
            return Optional.empty();
        }
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                JsonNode node = request.run();
                if (node.path("ok").asBoolean(false)) {
                    circuitBreaker.recordSuccess();
                    return Optional.of(node.path("result"));
                }
                int code = node.path("error_code").asInt();
                String description = node.path("description").asText("");
                if (code == 429 && attempt < 3) {
                    int retryAfter = node.path("parameters").path("retry_after").asInt(1);
                    if (retryAfter <= 10) {
                        sleep(retryAfter * 1000L);
                        continue;
                    }
                }
                if (description.contains("message is not modified")) {
                    circuitBreaker.recordSuccess();
                    return Optional.of(JsonNodeFactory.instance.objectNode());
                }
                if (code >= 500 || code == 429) {
                    circuitBreaker.recordFailure();
                } else {
                    // 4xx client errors (e.g. bad chat_id) do not indicate Telegram API outage
                    circuitBreaker.recordSuccess();
                }
                log.warn("Telegram {} failed: {} {}", method, code, description);
                return Optional.empty();
            } catch (Exception e) {
                if (attempt < 3 && !"getUpdates".equals(method)) {
                    sleep(700L * attempt);
                    continue;
                }
                circuitBreaker.recordFailure();
                log.warn("Telegram {} error: {}", method, e.getMessage());
                return Optional.empty();
            }
        }
        circuitBreaker.recordFailure();
        return Optional.empty();
    }

    private JsonNode readTree(java.io.InputStream body) throws java.io.IOException {
        JsonNode node = mapper.readTree(body);
        return node == null ? JsonNodeFactory.instance.objectNode() : node;
    }

    private String token() {
        return props.getTelegram().getBotToken().trim();
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Builds a parameter map, skipping null values (Telegram rejects explicit nulls). */
    static Map<String, Object> params(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i + 1] != null) map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
