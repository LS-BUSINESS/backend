package com.shop.application.payment.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.shop.common.CircuitBreaker;
import com.shop.common.CircuitBreakerRegistry;
import com.shop.config.AppProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal client for the Bakong Open API:
 * <ul>
 *   <li>{@code POST /v1/check_transaction_by_md5_list} (batch up to 50 md5s)</li>
 *   <li>{@code POST /v1/check_transaction_by_md5} (single md5 for manual "Check payment")</li>
 * </ul>
 */
@Slf4j
@Component
public class BakongClient {

    public static final int MAX_BATCH = 50;

    private final AppProperties props;
    private final RestClient client;
    private final CircuitBreaker circuitBreaker;

    @Autowired
    public BakongClient(AppProperties props, CircuitBreakerRegistry registry) {
        this.props = props;
        this.circuitBreaker = registry.getOrCreate("bakong", 4, Duration.ofSeconds(60));
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    /** Convenience constructor for unit tests. */
    public BakongClient(AppProperties props) {
        this(props, new CircuitBreakerRegistry(java.time.Clock.systemUTC()));
    }

    public enum Problem { NONE, NO_TOKEN, UNAUTHORIZED, NETWORK, API_ERROR }

    public record Transaction(String md5, String hash, BigDecimal amount, String currency,
                              String fromAccountId, String toAccountId) {
    }

    public record CheckResult(Map<String, Transaction> found, Problem problem, String message) {
        public static CheckResult ok(Map<String, Transaction> found) {
            return new CheckResult(found, Problem.NONE, null);
        }

        public static CheckResult error(Problem problem, String message) {
            return new CheckResult(Map.of(), problem, message);
        }
    }

    public CheckResult check(List<String> md5s) {
        if (md5s == null || md5s.isEmpty()) return CheckResult.ok(Map.of());
        String token = props.getKhqr().getBakongApiToken();
        if (token == null || token.isBlank()) return CheckResult.error(Problem.NO_TOKEN, "BAKONG_API_TOKEN is empty");
        if (!circuitBreaker.allowRequest()) {
            return CheckResult.error(Problem.NETWORK, "Bakong API temporarily paused (circuit breaker open)");
        }
        String base = baseUrl();
        try {
            JsonNode root = client.post()
                    .uri(base + "/v1/check_transaction_by_md5_list")
                    .header("Authorization", "Bearer " + token.trim())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("md5", md5s.stream().limit(MAX_BATCH).toList()))
                    .retrieve()
                    .body(JsonNode.class);
            CheckResult result = parseBatch(root);
            if (result.problem() == Problem.NONE) circuitBreaker.recordSuccess();
            else circuitBreaker.recordFailure();
            return result;
        } catch (org.springframework.web.client.HttpClientErrorException.Unauthorized e) {
            return CheckResult.error(Problem.UNAUTHORIZED, "Bakong API token rejected (401)");
        } catch (Exception e) {
            circuitBreaker.recordFailure();
            return CheckResult.error(Problem.NETWORK, e.getMessage());
        }
    }

    public CheckResult checkOne(String md5) {
        if (md5 == null || md5.isBlank()) return CheckResult.ok(Map.of());
        String token = props.getKhqr().getBakongApiToken();
        if (token == null || token.isBlank()) return CheckResult.error(Problem.NO_TOKEN, "BAKONG_API_TOKEN is empty");
        if (!circuitBreaker.allowRequest()) {
            return CheckResult.error(Problem.NETWORK, "Bakong API temporarily paused (circuit breaker open)");
        }
        String base = baseUrl();
        try {
            JsonNode root = client.post()
                    .uri(base + "/v1/check_transaction_by_md5")
                    .header("Authorization", "Bearer " + token.trim())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("md5", md5))
                    .retrieve()
                    .body(JsonNode.class);
            if (root == null) {
                circuitBreaker.recordFailure();
                return CheckResult.error(Problem.API_ERROR, "Empty response from Bakong");
            }
            int code = root.path("responseCode").asInt(-1);
            if (code == 0 && root.hasNonNull("data") && root.get("data").isObject()) {
                circuitBreaker.recordSuccess();
                Transaction tx = parseTx(md5, root.get("data"));
                return tx == null ? CheckResult.ok(Map.of()) : CheckResult.ok(Map.of(tx.md5(), tx));
            }
            if (code == 1 || code == 11) {
                circuitBreaker.recordSuccess();
                return CheckResult.ok(Map.of()); // transaction not found yet
            }
            circuitBreaker.recordFailure();
            return CheckResult.error(Problem.API_ERROR,
                    "Bakong responseCode=" + code + " " + root.path("responseMessage").asText(""));
        } catch (org.springframework.web.client.HttpClientErrorException.Unauthorized e) {
            return CheckResult.error(Problem.UNAUTHORIZED, "Bakong API token rejected (401)");
        } catch (Exception e) {
            circuitBreaker.recordFailure();
            return CheckResult.error(Problem.NETWORK, e.getMessage());
        }
    }

    private CheckResult parseBatch(JsonNode root) {
        if (root == null) return CheckResult.error(Problem.API_ERROR, "Empty response from Bakong");
        int code = root.path("responseCode").asInt(-1);
        if (code != 0) {
            return CheckResult.error(Problem.API_ERROR,
                    "Bakong responseCode=" + code + " " + root.path("responseMessage").asText(""));
        }
        Map<String, Transaction> out = new LinkedHashMap<>();
        JsonNode data = root.path("data");
        if (data.isArray()) {
            for (JsonNode item : data) {
                String status = item.path("status").asText("");
                if (!status.isEmpty() && !"SUCCESS".equalsIgnoreCase(status)) continue;
                JsonNode txNode = item.hasNonNull("data") && item.get("data").isObject() ? item.get("data") : item;
                String md5 = item.path("md5").asText(txNode.path("md5").asText(""));
                Transaction tx = parseTx(md5, txNode);
                if (tx != null) out.put(tx.md5(), tx);
            }
        }
        return CheckResult.ok(out);
    }

    private static Transaction parseTx(String fallbackMd5, JsonNode d) {
        if (d == null || !d.isObject()) return null;
        String hash = d.path("hash").asText("");
        if (hash.isBlank()) return null;
        String md5 = d.path("md5").asText(fallbackMd5);
        if (md5 == null || md5.isBlank()) return null;
        BigDecimal amount = d.hasNonNull("amount") ? new BigDecimal(d.get("amount").asText("0")) : null;
        String currency = d.path("currency").asText("");
        String from = d.path("fromAccountId").asText(null);
        String to = d.path("toAccountId").asText(null);
        return new Transaction(md5.toLowerCase(), hash, amount, currency, from, to);
    }

    private String baseUrl() {
        String u = props.getKhqr().getBakongApiUrl();
        if (u == null || u.isBlank()) return "https://api-bakong.nbc.gov.kh";
        return u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
    }
}
