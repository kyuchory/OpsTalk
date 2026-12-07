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
 * OpenAI Chat Completions API 를 흉내 내는 가짜 서버. 실제 API 키 없이 요청 내용과 스트리밍 처리를 확인합니다.
 *
 * <p>응답은 실제 API 의 스트리밍 형식({@code data: {chat.completion.chunk}} … {@code data: [DONE]})을 따릅니다.
 */
public class FakeOpenAiApi {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpServer server;
    private final List<JsonNode> requests = Collections.synchronizedList(new ArrayList<>());
    private final ConcurrentLinkedQueue<Reply> replies = new ConcurrentLinkedQueue<>();

    /** 응답 하나: 상태 코드와 본문 */
    public record Reply(int status, String contentType, String body) {}

    public FakeOpenAiApi() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/v1/chat/completions", this::handle);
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

    /** 다음 요청에 답변 토큰들을 스트리밍 */
    public void willAnswer(String... tokens) {
        replies.add(new Reply(200, "text/event-stream", stream("stop", tokens)));
    }

    /**
     * 다음 요청에 답 대신 도구 호출을 요청 (finish_reason=tool_calls). 실제 API 처럼 인자를 두 조각으로 나눠 보냅니다. Spring AI 가
     * 도구를 실행하고 결과를 담아 다시 요청하므로, 그 요청에 줄 답을 이어서 {@link #willAnswer} 로 넣습니다.
     *
     * @param argumentsJson 도구 인자 JSON, 예: {@code {"sku":"A-100"}}
     */
    public void willCallTool(String toolName, String argumentsJson) {
        StringBuilder sse = new StringBuilder();
        String callId = "call_" + toolName;
        chunk(
                sse,
                "{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{\"index\":0,\"id\":"
                        + quote(callId)
                        + ",\"type\":\"function\",\"function\":{\"name\":"
                        + quote(toolName)
                        + ",\"arguments\":\"\"}}]}",
                null);
        int half = argumentsJson.length() / 2;
        for (String part :
                new String[] {argumentsJson.substring(0, half), argumentsJson.substring(half)}) {
            chunk(
                    sse,
                    "{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":"
                            + quote(part)
                            + "}}]}",
                    null);
        }
        chunk(sse, "{}", "tool_calls");
        sse.append("data: [DONE]\n\n");
        replies.add(new Reply(200, "text/event-stream", sse.toString()));
    }

    /** 다음 요청을 콘텐츠 정책으로 막음 (답변 없음, finish_reason=content_filter) */
    public void willFilter() {
        replies.add(new Reply(200, "text/event-stream", stream("content_filter")));
    }

    /** 다음 요청에 API 오류 */
    public void willFail(int status) {
        replies.add(
                new Reply(
                        status,
                        "application/json",
                        "{\"error\":{\"message\":\"fake error\",\"type\":\"invalid_request_error\","
                                + "\"param\":null,\"code\":null}}"));
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.add(JSON.readTree(exchange.getRequestBody()));
        Reply reply = replies.poll();
        if (reply == null) {
            reply = new Reply(200, "text/event-stream", stream("stop", "기본 ", "답변"));
        }
        byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", reply.contentType());
        exchange.sendResponseHeaders(reply.status(), body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static String stream(String finishReason, String... tokens) {
        StringBuilder sse = new StringBuilder();
        chunk(sse, "{\"role\":\"assistant\",\"content\":\"\"}", null);
        for (String token : tokens) {
            chunk(sse, "{\"content\":" + quote(token) + "}", null);
        }
        chunk(sse, "{}", finishReason);
        sse.append("data: [DONE]\n\n");
        return sse.toString();
    }

    private static void chunk(StringBuilder sse, String delta, String finishReason) {
        sse.append("data: {\"id\":\"chatcmpl-fake\",\"object\":\"chat.completion.chunk\",")
                .append("\"created\":1765000000,\"model\":\"gpt-4.1-mini\",")
                .append("\"choices\":[{\"index\":0,\"delta\":")
                .append(delta)
                .append(",\"logprobs\":null,\"finish_reason\":")
                .append(finishReason == null ? "null" : "\"" + finishReason + "\"")
                .append("}]}\n\n");
    }

    private static String quote(String text) {
        try {
            return JSON.writeValueAsString(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
