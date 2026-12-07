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
    private final java.util.concurrent.atomic.AtomicInteger embeddingCalls =
            new java.util.concurrent.atomic.AtomicInteger();
    private volatile boolean embeddingsFail;

    /** 임베딩 벡터 차원 (text-embedding-3-small 과 같게, vector_store 의 vector(1536)) */
    public static final int DIMENSIONS = 1536;

    /** 응답 하나: 상태 코드와 본문 */
    public record Reply(int status, String contentType, String body) {}

    public FakeOpenAiApi() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/v1/chat/completions", this::handle);
        server.createContext("/v1/embeddings", this::embed);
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
        embeddingsFail = false;
    }

    /** 임베딩 요청 횟수 */
    public int embeddingCalls() {
        return embeddingCalls.get();
    }

    /** 이후 임베딩 요청을 모두 500 으로 */
    public void failEmbeddings() {
        embeddingsFail = true;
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
        willSayThenCallTool(null, toolName, argumentsJson);
    }

    /** 도구를 부르기 전에 글자를 먼저 보냄 (실제 모델이 "확인해 볼게요" 처럼 말한 뒤 도구를 부르는 경우) */
    public void willSayThenCallTool(String preamble, String toolName, String argumentsJson) {
        StringBuilder sse = new StringBuilder();
        if (preamble != null) {
            chunk(sse, "{\"role\":\"assistant\",\"content\":" + quote(preamble) + "}", null);
        }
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

    /**
     * 가짜 임베딩: 글자 2개씩(바이그램)을 해시해 1536칸에 세고 길이 1로 맞춤. 글자가 많이 겹치는 글끼리 코사인 유사도가 높으므로, 의미 검색은 아니지만 "재처리
     * 순서" 질문이 재처리 우선순위 섹션을 찾는지 같은 검색 흐름은 확인할 수 있습니다.
     */
    private void embed(HttpExchange exchange) throws IOException {
        embeddingCalls.incrementAndGet();
        JsonNode request = JSON.readTree(exchange.getRequestBody());
        if (embeddingsFail) {
            respond(
                    exchange,
                    500,
                    "{\"error\":{\"message\":\"fake embedding error\",\"type\":\"server_error\"}}");
            return;
        }
        List<String> inputs = new ArrayList<>();
        if (request.get("input").isArray()) {
            request.get("input").forEach(n -> inputs.add(n.asText()));
        } else {
            inputs.add(request.get("input").asText());
        }
        StringBuilder data = new StringBuilder();
        for (int i = 0; i < inputs.size(); i++) {
            data.append(i == 0 ? "" : ",")
                    .append("{\"object\":\"embedding\",\"index\":")
                    .append(i)
                    .append(",\"embedding\":")
                    .append(JSON.writeValueAsString(vector(inputs.get(i))))
                    .append('}');
        }
        respond(
                exchange,
                200,
                "{\"object\":\"list\",\"data\":["
                        + data
                        + "],\"model\":\"text-embedding-3-small\","
                        + "\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}");
    }

    static float[] vector(String text) {
        float[] v = new float[DIMENSIONS];
        String t = text.replaceAll("\\s+", " ").strip();
        for (int i = 0; i + 1 < t.length(); i++) {
            v[Math.floorMod(t.substring(i, i + 2).hashCode(), DIMENSIONS)] += 1;
        }
        double norm = 0;
        for (float x : v) {
            norm += x * x;
        }
        norm = norm == 0 ? 1 : Math.sqrt(norm);
        for (int i = 0; i < v.length; i++) {
            v[i] = (float) (v[i] / norm);
        }
        return v;
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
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
