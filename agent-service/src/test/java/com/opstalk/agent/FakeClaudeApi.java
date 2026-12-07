package com.opstalk.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Claude Messages API 를 흉내 내는 가짜 서버. 실제 API 키 없이 요청 내용과 스트리밍 처리를 확인합니다.
 *
 * <p>응답은 실제 API 의 SSE 형식(message_start → content_block_* → message_delta → message_stop)을 따릅니다. 실제
 * 모델처럼 답변 앞에 thinking 블록을 넣습니다.
 */
public class FakeClaudeApi {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpServer server;
    private final List<JsonNode> requests = Collections.synchronizedList(new ArrayList<>());
    private final ConcurrentLinkedQueue<Reply> replies = new ConcurrentLinkedQueue<>();

    /** 응답 하나: 상태 코드와 본문 */
    public record Reply(int status, String contentType, String body) {}

    public FakeClaudeApi() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/v1/messages", this::handle);
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void stop() {
        server.stop(0);
    }

    public void reset() {
        requests.clear();
        replies.clear();
    }

    /** 받은 요청 본문들 (JSON) */
    public List<JsonNode> requests() {
        return List.copyOf(requests);
    }

    /** 다음 요청에 답변 토큰들을 스트리밍 (앞에 thinking 블록 포함) */
    public void willAnswer(String... tokens) {
        replies.add(new Reply(200, "text/event-stream", stream("end_turn", tokens)));
    }

    /** 다음 요청을 안전상 거절 (답변 없음, stop_reason=refusal) */
    public void willRefuse() {
        replies.add(new Reply(200, "text/event-stream", stream("refusal")));
    }

    /** 다음 요청에 API 오류 */
    public void willFail(int status) {
        replies.add(
                new Reply(
                        status,
                        "application/json",
                        "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
                                + "\"message\":\"fake error\"}}"));
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.add(JSON.readTree(exchange.getRequestBody()));
        Reply reply = replies.poll();
        if (reply == null) {
            reply = new Reply(200, "text/event-stream", stream("end_turn", "기본 ", "답변"));
        }
        byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", reply.contentType());
        exchange.sendResponseHeaders(reply.status(), body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static String stream(String stopReason, String... tokens) {
        StringBuilder sse = new StringBuilder();
        event(
                sse,
                "message_start",
                "{\"type\":\"message_start\",\"message\":{\"id\":\"msg_fake\",\"type\":\"message\","
                        + "\"role\":\"assistant\",\"model\":\"claude-sonnet-5-5\",\"content\":[],"
                        + "\"stop_reason\":null,\"stop_sequence\":null,"
                        + "\"usage\":{\"input_tokens\":10,\"output_tokens\":1}}}");
        // 생각 과정 (화면에 나가면 안 됨)
        event(
                sse,
                "content_block_start",
                "{\"type\":\"content_block_start\",\"index\":0,"
                    + "\"content_block\":{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"\"}}");
        event(
                sse,
                "content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":0,"
                    + "\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"SECRET-THINKING\"}}");
        event(
                sse,
                "content_block_delta",
                "{\"type\":\"content_block_delta\",\"index\":0,"
                        + "\"delta\":{\"type\":\"signature_delta\",\"signature\":\"SIG\"}}");
        event(sse, "content_block_stop", "{\"type\":\"content_block_stop\",\"index\":0}");
        if (tokens.length > 0) {
            event(
                    sse,
                    "content_block_start",
                    "{\"type\":\"content_block_start\",\"index\":1,"
                            + "\"content_block\":{\"type\":\"text\",\"text\":\"\"}}");
            for (String token : tokens) {
                event(
                        sse,
                        "content_block_delta",
                        "{\"type\":\"content_block_delta\",\"index\":1,"
                                + "\"delta\":{\"type\":\"text_delta\",\"text\":"
                                + quote(token)
                                + "}}");
            }
            event(sse, "content_block_stop", "{\"type\":\"content_block_stop\",\"index\":1}");
        }
        event(
                sse,
                "message_delta",
                "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\""
                        + stopReason
                        + "\",\"stop_sequence\":null},\"usage\":{\"output_tokens\":5}}");
        event(sse, "message_stop", "{\"type\":\"message_stop\"}");
        return sse.toString();
    }

    private static void event(StringBuilder sse, String name, String data) {
        sse.append("event: ")
                .append(name)
                .append('\n')
                .append("data: ")
                .append(data)
                .append("\n\n");
    }

    private static String quote(String text) {
        try {
            return JSON.writeValueAsString(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
