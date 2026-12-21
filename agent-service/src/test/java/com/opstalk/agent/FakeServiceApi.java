package com.opstalk.agent;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/**
 * 주문·재고 서비스를 흉내 내는 가짜 서버. 경로(쿼리 포함)별로 응답을 정해 두고, 받은 요청을 기록합니다.
 *
 * <p>정하지 않은 경로는 404 {@code NOT_FOUND}. 쓰기 API 는 {@link #willReturn(String, String, int, String)} 로
 * 메서드까지 정하고, 받은 멱등성 키·운영자 ID·본문을 {@link #requests()} 로 확인합니다.
 */
public class FakeServiceApi {

    private final HttpServer server;
    private final Map<String, Reply> replies = new ConcurrentHashMap<>();
    private final List<Request> requests = Collections.synchronizedList(new ArrayList<>());

    public record Reply(int status, String body) {}

    /** 받은 요청: 경로(쿼리 포함, 디코딩됨), X-Trace-Id·Idempotency-Key·X-Operator-Id 헤더, 본문 */
    public record Request(
            String method,
            String pathAndQuery,
            String traceId,
            String idempotencyKey,
            String operatorId,
            String body) {}

    /** 응답 전에 기다릴 시간 (동시 요청 테스트에서 실행 구간을 겹치게) */
    private volatile Duration delay = Duration.ZERO;

    public FakeServiceApi() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool()); // 동시 요청을 동시에 처리
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void stop() {
        server.stop(0);
    }

    public void reset() {
        replies.clear();
        requests.clear();
        delay = Duration.ZERO;
    }

    /** 경로(쿼리 포함, 디코딩된 글자)에 줄 응답. 메서드 구분 없음 (조회용) */
    public void willReturn(String pathAndQuery, int status, String json) {
        replies.put(pathAndQuery, new Reply(status, json));
    }

    /** 메서드 + 경로에 줄 응답 (쓰기 API 용). 메서드 없이 정한 응답보다 우선 */
    public void willReturn(String method, String pathAndQuery, int status, String json) {
        replies.put(method + " " + pathAndQuery, new Reply(status, json));
    }

    public void delayEachResponse(Duration delay) {
        this.delay = delay;
    }

    public List<Request> requests() {
        return List.copyOf(requests);
    }

    /** 해당 메서드·경로로 받은 요청 */
    public List<Request> requests(String method, String pathAndQuery) {
        return requests().stream()
                .filter(r -> r.method().equals(method) && r.pathAndQuery().equals(pathAndQuery))
                .toList();
    }

    private void handle(HttpExchange exchange) throws IOException {
        String query = exchange.getRequestURI().getQuery();
        String key = exchange.getRequestURI().getPath() + (query == null ? "" : "?" + query);
        String method = exchange.getRequestMethod();
        String requestBody;
        try (var in = exchange.getRequestBody()) {
            requestBody = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        var headers = exchange.getRequestHeaders();
        requests.add(
                new Request(
                        method,
                        key,
                        headers.getFirst("X-Trace-Id"),
                        headers.getFirst("Idempotency-Key"),
                        headers.getFirst("X-Operator-Id"),
                        requestBody));
        if (!delay.isZero()) {
            try {
                Thread.sleep(delay.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        Reply reply = replies.get(method + " " + key);
        if (reply == null) {
            reply =
                    replies.getOrDefault(
                            key,
                            new Reply(
                                    404,
                                    "{\"code\":\"NOT_FOUND\",\"message\":\"없음\",\"traceId\":\"t\"}"));
        }
        byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(reply.status(), body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
