package com.opstalk.agent;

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

/**
 * 주문·재고 서비스를 흉내 내는 가짜 서버. 경로(쿼리 포함)별로 응답을 정해 두고, 받은 요청을 기록합니다.
 *
 * <p>정하지 않은 경로는 404 {@code NOT_FOUND}.
 */
public class FakeServiceApi {

    private final HttpServer server;
    private final Map<String, Reply> replies = new ConcurrentHashMap<>();
    private final List<Request> requests = Collections.synchronizedList(new ArrayList<>());

    public record Reply(int status, String body) {}

    /** 받은 요청: 경로(쿼리 포함, 디코딩됨)와 X-Trace-Id 헤더 */
    public record Request(String pathAndQuery, String traceId) {}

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

    /** GET 경로(쿼리 포함, 디코딩된 글자)에 줄 응답 */
    public void willReturn(String pathAndQuery, int status, String json) {
        replies.put(pathAndQuery, new Reply(status, json));
    }

    public List<Request> requests() {
        return List.copyOf(requests);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String query = exchange.getRequestURI().getQuery();
        String key = exchange.getRequestURI().getPath() + (query == null ? "" : "?" + query);
        requests.add(new Request(key, exchange.getRequestHeaders().getFirst("X-Trace-Id")));
        Reply reply =
                replies.getOrDefault(
                        key,
                        new Reply(
                                404,
                                "{\"code\":\"NOT_FOUND\",\"message\":\"없음\",\"traceId\":\"t\"}"));
        byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(reply.status(), body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
