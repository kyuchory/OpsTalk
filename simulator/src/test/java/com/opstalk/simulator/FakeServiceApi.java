package com.opstalk.simulator;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 주문·재고 서비스를 흉내 내는 가짜 서버. "메서드 경로(쿼리 포함)" 별로 응답을 정하고, 받은 요청을 기록합니다. 정하지 않으면 404 */
public class FakeServiceApi {

    private final HttpServer server;
    private final Map<String, Reply> replies = new ConcurrentHashMap<>();
    private final List<Request> requests = Collections.synchronizedList(new ArrayList<>());

    public record Reply(int status, String body) {}

    /** 받은 요청 */
    public record Request(
            String method,
            String pathAndQuery,
            String idempotencyKey,
            String traceId,
            String body) {}

    public FakeServiceApi() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", this::handle);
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
    }

    /** 예: willReturn("GET /customers", 200, "[...]") */
    public void willReturn(String methodAndPath, int status, String json) {
        replies.put(methodAndPath, new Reply(status, json));
    }

    public List<Request> requests(String method, String path) {
        synchronized (requests) {
            return requests.stream()
                    .filter(r -> r.method().equals(method) && r.pathAndQuery().startsWith(path))
                    .toList();
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        String query = exchange.getRequestURI().getQuery();
        String path = exchange.getRequestURI().getPath() + (query == null ? "" : "?" + query);
        String method = exchange.getRequestMethod();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(
                new Request(
                        method,
                        path,
                        exchange.getRequestHeaders().getFirst("Idempotency-Key"),
                        exchange.getRequestHeaders().getFirst("X-Trace-Id"),
                        body));
        Reply reply =
                replies.getOrDefault(
                        method + " " + path,
                        new Reply(
                                404,
                                "{\"code\":\"NOT_FOUND\",\"message\":\"없음\",\"traceId\":\"t\"}"));
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
