package com.opstalk.simulator;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.simulator.FakeServiceApi.Request;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 시뮬레이터 API (docs/06 7장). 주문·재고 서비스는 {@link FakeServiceApi} */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BurstIntegrationTest {

    static final FakeServiceApi orderService = new FakeServiceApi();
    static final FakeServiceApi stockService = new FakeServiceApi();

    static final String CUSTOMERS =
            "[{\"customerId\":1,\"name\":\"OO상사\",\"grade\":\"PRIORITY\"},"
                    + "{\"customerId\":2,\"name\":\"△△유통\",\"grade\":\"NORMAL\"}]";
    static final String STOCKS =
            "[{\"sku\":\"A-100\",\"productName\":\"무선 바코드 스캐너\",\"onHand\":10,\"reserved\":0,"
                    + "\"available\":10,\"updatedAt\":\"2026-12-09T00:00:00Z\"}]";

    @DynamicPropertySource
    static void urls(DynamicPropertyRegistry registry) {
        registry.add("services.order-url", orderService::baseUrl);
        registry.add("services.stock-url", stockService::baseUrl);
    }

    @AfterAll
    static void stop() {
        orderService.stop();
        stockService.stop();
    }

    @LocalServerPort int port;
    @Autowired ObjectMapper objectMapper;
    final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void reset() {
        orderService.reset();
        stockService.reset();
        orderService.willReturn("GET /customers", 200, CUSTOMERS);
        orderService.willReturn(
                "POST /orders", 202, "{\"orderId\":1,\"status\":\"PENDING\",\"createdAt\":\"x\"}");
    }

    @Test
    void 요청한_수만큼_무작위_외부_채널_주문을_보내고_진행을_알려준다() throws Exception {
        // given
        stockService.willReturn("GET /stocks?skus=A-100,B-999", 200, STOCKS);

        // when
        HttpResponse<String> started =
                post("{\"count\":6,\"skus\":[\"A-100\",\"B-999\"],\"intervalMs\":10}");

        // then: 202, 바로 돌아오고 끝까지 보냄
        assertThat(started.statusCode()).isEqualTo(202);
        JsonNode accepted = objectMapper.readTree(started.body());
        assertThat(accepted.get("count").asInt()).isEqualTo(6);
        String burstId = accepted.get("burstId").asText();
        JsonNode progress = awaitDone(burstId);
        assertThat(progress.get("requested").asInt()).isEqualTo(6);
        assertThat(progress.get("sent").asInt()).isEqualTo(6);
        assertThat(progress.get("failed").asInt()).isZero();

        List<Request> orders = orderService.requests("POST", "/orders");
        assertThat(orders).hasSize(6);
        // 주문마다 새 멱등성 키, 시작 요청의 traceId 를 이어 받음
        assertThat(orders.stream().map(Request::idempotencyKey).collect(Collectors.toSet()))
                .hasSize(6)
                .doesNotContainNull();
        String traceId = started.headers().firstValue("X-Trace-Id").orElseThrow();
        assertThat(orders).allSatisfy(r -> assertThat(r.traceId()).isEqualTo(traceId));
        for (Request r : orders) {
            JsonNode body = objectMapper.readTree(r.body());
            assertThat(body.get("channel").asText()).isEqualTo("EXTERNAL");
            assertThat(body.get("customerId").asLong()).isIn(1L, 2L);
            assertThat(body.get("quantity").asInt()).isBetween(1, 20);
            String sku = body.get("sku").asText();
            assertThat(sku).isIn("A-100", "B-999");
            // 재고에 없는 품목은 품목 코드를 이름으로 (주문 서비스가 UNKNOWN_SKU 보류로 처리)
            assertThat(body.get("productName").asText())
                    .isEqualTo(sku.equals("A-100") ? "무선 바코드 스캐너" : "B-999");
        }
    }

    @Test
    void 주문_서비스가_거절한_주문은_실패로_센다() throws Exception {
        // given
        stockService.willReturn("GET /stocks?skus=A-100", 200, STOCKS);
        orderService.willReturn(
                "POST /orders",
                500,
                "{\"code\":\"INTERNAL_ERROR\",\"message\":\"오류\",\"traceId\":\"t\"}");

        // when
        HttpResponse<String> started = post("{\"count\":3,\"skus\":[\"A-100\"],\"intervalMs\":0}");

        // then
        JsonNode progress =
                awaitDone(objectMapper.readTree(started.body()).get("burstId").asText());
        assertThat(progress.get("sent").asInt()).isZero();
        assertThat(progress.get("failed").asInt()).isEqualTo(3);
    }

    @Test
    void 거래처를_가져오지_못하면_502이고_주문은_보내지_않는다() throws Exception {
        // given
        orderService.willReturn(
                "GET /customers",
                503,
                "{\"code\":\"INTERNAL_ERROR\",\"message\":\"오류\",\"traceId\":\"t\"}");

        // when
        HttpResponse<String> response = post("{\"count\":3,\"skus\":[\"A-100\"],\"intervalMs\":0}");

        // then
        assertThat(response.statusCode()).isEqualTo(502);
        assertThat(objectMapper.readTree(response.body()).get("code").asText())
                .isEqualTo("DOWNSTREAM_FAILED");
        Thread.sleep(100);
        assertThat(orderService.requests("POST", "/orders")).isEmpty();
    }

    @Test
    void 요청_값이_범위를_벗어나면_400이다() throws Exception {
        for (String body :
                Set.of(
                        "{\"count\":0,\"skus\":[\"A-100\"],\"intervalMs\":0}",
                        "{\"count\":501,\"skus\":[\"A-100\"],\"intervalMs\":0}",
                        "{\"count\":1,\"skus\":[],\"intervalMs\":0}",
                        "{\"count\":1,\"skus\":[\" \"],\"intervalMs\":0}",
                        "{\"count\":1,\"skus\":[\"A-100\"],\"intervalMs\":-1}")) {
            HttpResponse<String> response = post(body);
            assertThat(response.statusCode()).as(body).isEqualTo(400);
            assertThat(objectMapper.readTree(response.body()).get("code").asText())
                    .isEqualTo("VALIDATION_FAILED");
        }
    }

    @Test
    void 없는_시뮬레이션을_조회하면_404다() throws Exception {
        HttpResponse<String> response = get("/simulator/bursts/b-nothing");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(objectMapper.readTree(response.body()).get("code").asText())
                .isEqualTo("NOT_FOUND");
    }

    private JsonNode awaitDone(String burstId) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (true) {
            JsonNode progress = objectMapper.readTree(get("/simulator/bursts/" + burstId).body());
            int finished = progress.get("sent").asInt() + progress.get("failed").asInt();
            if (finished >= progress.get("requested").asInt() || System.nanoTime() > deadline) {
                return progress;
            }
            Thread.sleep(20);
        }
    }

    private HttpResponse<String> post(String json) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/simulator/bursts"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
