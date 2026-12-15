package com.opstalk.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * Gateway(/api/**) 를 거쳐 서비스를 부르는 E2E 클라이언트. 로그인 쿠키를 들고 다닙니다.
 *
 * <p>쓰기 API 는 Idempotency-Key 를 붙입니다(06 1.2). 키를 주지 않으면 매번 새 UUID.
 */
final class OpsApi {

    static final ObjectMapper JSON = new ObjectMapper();

    /** 응답 상태와 본문(JSON 이 아니면 null) */
    record Response(int status, JsonNode body) {}

    private final String baseUrl;
    private final HttpClient http;

    OpsApi(String baseUrl) {
        this.baseUrl = baseUrl;
        this.http =
                HttpClient.newBuilder()
                        .cookieHandler(new CookieManager())
                        .connectTimeout(Duration.ofSeconds(5))
                        .build();
    }

    void login(String username, String password) {
        Response r = post("/auth/login", Map.of("username", username, "password", password), null);
        if (r.status() != 200) {
            throw new IllegalStateException("로그인 실패: " + r);
        }
    }

    /** 수동 주문 등록 → orderId */
    long createOrder(long customerId, String sku, String productName, int quantity) {
        Response r =
                post(
                        "/orders",
                        Map.of(
                                "customerId", customerId,
                                "sku", sku,
                                "productName", productName,
                                "quantity", quantity,
                                "channel", "MANUAL"),
                        newKey());
        expect(r, 202);
        return r.body().get("orderId").asLong();
    }

    JsonNode order(long orderId) {
        return expect(get("/orders/" + orderId), 200).body();
    }

    Response ship(long orderId, String key) {
        return post("/orders/" + orderId + "/ship", Map.of(), key);
    }

    Response cancel(long orderId) {
        return post("/orders/" + orderId + "/cancel", Map.of(), newKey());
    }

    Response retry(long orderId) {
        return post("/orders/" + orderId + "/retry", Map.of(), newKey());
    }

    void receive(String sku, int quantity) {
        expect(post("/stocks/" + sku + "/receipts", Map.of("quantity", quantity), newKey()), 201);
    }

    /** 원본 재고 {sku, onHand, reserved, available, ...} */
    JsonNode stock(String sku) {
        return expect(get("/stocks/" + sku), 200).body();
    }

    /** 놓친 알림 조회 (afterId 보다 큰 최신 limit 개) */
    JsonNode notifications(long afterId) {
        return expect(get("/notifications?afterId=" + afterId + "&limit=100"), 200).body();
    }

    /** readModel 주문 현황 (sku 로 거름) */
    JsonNode viewOrders(String sku) {
        return expect(get("/agent/views/orders?sku=" + sku + "&size=50"), 200).body();
    }

    /** readModel 재고 현황에서 품목 하나 (없으면 null) */
    JsonNode viewStock(String sku) {
        for (JsonNode row : expect(get("/agent/views/stocks"), 200).body()) {
            if (row.get("sku").asText().equals(sku)) {
                return row;
            }
        }
        return null;
    }

    /** 확인 카드 최신 상태 */
    JsonNode action(UUID actionId) {
        return expect(get("/agent/actions/" + actionId), 200).body();
    }

    Response confirmAction(UUID actionId) {
        return post("/agent/actions/" + actionId + "/confirm", Map.of(), newKey());
    }

    Response retryFailedAction(UUID actionId) {
        return post("/agent/actions/" + actionId + "/retry-failed", Map.of(), newKey());
    }

    static String newKey() {
        return UUID.randomUUID().toString();
    }

    Response get(String path) {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + "/api" + path)).GET());
    }

    Response post(String path, Object body, String idempotencyKey) {
        try {
            HttpRequest.Builder b =
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api" + path))
                            .header("Content-Type", "application/json")
                            .POST(
                                    HttpRequest.BodyPublishers.ofString(
                                            JSON.writeValueAsString(body)));
            if (idempotencyKey != null) {
                b.header("Idempotency-Key", idempotencyKey);
            }
            return send(b);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private Response send(HttpRequest.Builder builder) {
        try {
            HttpResponse<String> r =
                    http.send(
                            builder.timeout(Duration.ofSeconds(15)).build(),
                            HttpResponse.BodyHandlers.ofString());
            JsonNode body = null;
            if (!r.body().isBlank()) {
                try {
                    body = JSON.readTree(r.body());
                } catch (IOException ignored) {
                    // JSON 아님
                }
            }
            return new Response(r.statusCode(), body);
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Gateway(" + baseUrl + ") 에 연결할 수 없습니다. compose 를 띄웠나요?", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static Response expect(Response r, int status) {
        if (r.status() != status) {
            throw new AssertionError("기대 " + status + ", 실제 " + r);
        }
        return r;
    }
}
