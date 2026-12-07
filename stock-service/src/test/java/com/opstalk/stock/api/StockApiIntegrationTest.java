package com.opstalk.stock.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.Snapshot;
import com.opstalk.common.event.Topics;
import com.opstalk.common.event.payload.StockReceivedPayload;
import com.opstalk.common.web.ErrorResponse;
import com.opstalk.stock.KafkaTestContainer;
import com.opstalk.stock.PostgresTestContainer;
import com.opstalk.stock.application.StockCommandService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.kafka.KafkaConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 재고 API (docs/06 4장). 09 완료 기준: 입고 → stock-events 에 StockReceived · 같은 키 입고 2회 → 1회 반영 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresTestContainer.class, KafkaTestContainer.class})
@ActiveProfiles("test")
class StockApiIntegrationTest {

    static final String SKU = "A-100";

    @Autowired TestRestTemplate rest;
    @Autowired JdbcTemplate jdbc;
    @Autowired StockCommandService stockCommandService;
    @Autowired KafkaConnectionDetails kafka;
    @Autowired EnvelopeReader envelopeReader;
    @Autowired ObjectMapper objectMapper;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM stock_receipt");
        jdbc.update("DELETE FROM idempotency_record");
        jdbc.update("DELETE FROM outbox");
        jdbc.update("DELETE FROM stock_reservation");
        jdbc.update("DELETE FROM processed_events");
        jdbc.update("UPDATE stock SET on_hand = 0, reserved = 0, version = 0");
    }

    // ---- 입고 ----

    @Test
    void 입고하면_201과_변경_후_재고를_돌려준다() {
        // when
        ResponseEntity<ReceiptResponse> res = receive(SKU, "k-1", 50, "12/3 오전 입고");

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(201);
        assertThat(res.getBody().sku()).isEqualTo(SKU);
        assertThat(res.getBody().quantity()).isEqualTo(50);
        assertThat(res.getBody().snapshot())
                .isEqualTo(new ReceiptResponse.SnapshotResponse(50, 0, 50));
        assertThat(onHand(SKU)).isEqualTo(50);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT received_by FROM stock_receipt WHERE receipt_id = ?",
                                Long.class,
                                res.getBody().receiptId()))
                .isEqualTo(7L);
    }

    @Test
    void 같은_키로_두_번_입고해도_한_번만_반영된다() {
        // when
        ResponseEntity<ReceiptResponse> first = receive(SKU, "k-twice", 50, null);
        ResponseEntity<ReceiptResponse> second = receive(SKU, "k-twice", 50, null);

        // then
        assertThat(onHand(SKU)).isEqualTo(50);
        assertThat(receiptCount()).isEqualTo(1);
        assertThat(second.getStatusCode().value()).isEqualTo(201);
        assertThat(second.getBody()).isEqualTo(first.getBody());
        assertThat(second.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
    }

    @Test
    void 다른_키로_두_번_입고하면_두_번_반영된다() {
        receive(SKU, "k-a", 50, null);
        receive(SKU, "k-b", 50, null);

        assertThat(onHand(SKU)).isEqualTo(100);
    }

    @Test
    void 수량이_0이면_400_VALIDATION_FAILED() {
        ResponseEntity<ErrorResponse> res = receiveError(SKU, "k-0", "{\"quantity\":0}", true);

        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(res.getBody().code()).isEqualTo("VALIDATION_FAILED");
        assertThat(res.getBody().details()).containsKey("fields");
    }

    @Test
    void 없는_품목_입고는_404_PRODUCT_NOT_FOUND이고_키가_남지_않는다() {
        ResponseEntity<ErrorResponse> res =
                receiveError("NO-SKU", "k-404", "{\"quantity\":1}", true);

        assertThat(res.getStatusCode().value()).isEqualTo(404);
        assertThat(res.getBody().code()).isEqualTo("PRODUCT_NOT_FOUND");
        assertThat(res.getBody().message()).isEqualTo("품목 NO-SKU을(를) 찾을 수 없습니다.");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_record", Integer.class))
                .isZero();
        assertThat(outboxCount()).isZero();
    }

    @Test
    void 키가_없으면_400_IDEMPOTENCY_KEY_REQUIRED() {
        ResponseEntity<ErrorResponse> res = receiveError(SKU, null, "{\"quantity\":1}", true);

        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(res.getBody().code()).isEqualTo("IDEMPOTENCY_KEY_REQUIRED");
    }

    @Test
    void 운영자가_없으면_401() {
        ResponseEntity<ErrorResponse> res = receiveError(SKU, "k-op", "{\"quantity\":1}", false);

        assertThat(res.getStatusCode().value()).isEqualTo(401);
        assertThat(res.getBody().code()).isEqualTo("UNAUTHENTICATED");
        assertThat(onHand(SKU)).isZero();
    }

    // ---- 이벤트 (09b) ----

    @Test
    void 입고하면_StockReceived가_stock_events로_발행된다() {
        // when
        ResponseEntity<ReceiptResponse> res =
                receive(SKU, "k-event", 50, "12/3 오전 입고", "trace-receive");

        // then: 봉투·페이로드가 docs/04 5장 StockReceived 와 같음
        EventEnvelope event = awaitStockEvent(res.getBody().receiptId());
        assertThat(event.eventType()).isEqualTo(EventTypes.STOCK_RECEIVED);
        assertThat(event.aggregateId()).isEqualTo(SKU);
        assertThat(event.traceId()).isEqualTo("trace-receive");
        assertThat(event.operatorId()).isEqualTo(7L);
        assertThat(event.payloadAs(objectMapper, StockReceivedPayload.class))
                .isEqualTo(
                        new StockReceivedPayload(
                                res.getBody().receiptId(),
                                SKU,
                                "무선 바코드 스캐너",
                                50,
                                new Snapshot(50, 0, 50, 1)));
    }

    @Test
    void 같은_키로_다시_입고해도_이벤트는_한_번만_기록된다() {
        receive(SKU, "k-event-twice", 50, null);
        receive(SKU, "k-event-twice", 50, null);

        assertThat(outboxCount()).isEqualTo(1);
    }

    @Test
    void 시드_입고는_운영자_없는_이벤트로_기록된다() {
        stockCommandService.seedIfEmpty(Map.of("B-200", 5));

        String operatorId =
                jdbc.queryForObject("SELECT payload ->> 'operatorId' FROM outbox", String.class);
        assertThat(operatorId).isNull();
    }

    // ---- 조회 ----

    @Test
    void 재고_단건_조회() {
        // given
        receive(SKU, "k-get", 30, null);

        // when
        StockResponse stock = rest.getForObject("/stocks/" + SKU, StockResponse.class);

        // then
        assertThat(stock.productName()).isEqualTo("무선 바코드 스캐너");
        assertThat(stock.onHand()).isEqualTo(30);
        assertThat(stock.available()).isEqualTo(30);
        assertThat(stock.updatedAt()).isNotNull();
    }

    @Test
    void 없는_품목_조회는_404() {
        ResponseEntity<ErrorResponse> res =
                rest.getForEntity("/stocks/NO-SKU", ErrorResponse.class);

        assertThat(res.getStatusCode().value()).isEqualTo(404);
        assertThat(res.getBody().code()).isEqualTo("PRODUCT_NOT_FOUND");
    }

    @Test
    void 다건_조회는_없는_sku를_빼고_sku_순으로_돌려준다() {
        ResponseEntity<List<StockResponse>> res =
                rest.exchange(
                        "/stocks?skus=C-300,NO-SKU,A-100",
                        HttpMethod.GET,
                        null,
                        new ParameterizedTypeReference<>() {});

        assertThat(res.getBody()).extracting(StockResponse::sku).containsExactly("A-100", "C-300");
    }

    @Test
    void 다건_조회에_skus가_없으면_400() {
        ResponseEntity<ErrorResponse> res = rest.getForEntity("/stocks", ErrorResponse.class);

        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(res.getBody().code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void 품목_검색은_sku와_이름_부분_일치() {
        assertThat(searchProducts("스캐너")).extracting(ProductResponse::sku).containsExactly("A-100");
        assertThat(searchProducts("b-2")).extracting(ProductResponse::sku).containsExactly("B-200");
        assertThat(searchProducts("라벨"))
                .extracting(ProductResponse::sku)
                .containsExactly("B-200", "C-300");
        assertThat(searchProducts("")).hasSize(4);
    }

    @Test
    void 입고_이력은_최신순_목록_응답() {
        // given
        receive(SKU, "k-h1", 10, "첫 입고");
        receive(SKU, "k-h2", 20, "두 번째");
        receive(SKU, "k-h3", 30, "세 번째");

        // when
        ResponseEntity<Map<String, Object>> res =
                rest.exchange(
                        "/stocks/" + SKU + "/receipts?page=0&size=2",
                        HttpMethod.GET,
                        null,
                        new ParameterizedTypeReference<>() {});

        // then: docs/06 1.4 목록 응답
        assertThat(res.getBody())
                .containsEntry("page", 0)
                .containsEntry("size", 2)
                .containsEntry("totalElements", 3);
        assertThat((List<Map<String, Object>>) res.getBody().get("content"))
                .extracting(r -> r.get("memo"))
                .containsExactly("세 번째", "두 번째");
    }

    @Test
    void 입고_이력_size가_100을_넘으면_400() {
        ResponseEntity<ErrorResponse> res =
                rest.getForEntity("/stocks/" + SKU + "/receipts?size=101", ErrorResponse.class);

        assertThat(res.getStatusCode().value()).isEqualTo(400);
    }

    // ---- 시드 ----

    @Test
    void 초기_재고_시드는_입고_이력이_비어_있을_때만_넣는다() {
        // when
        boolean first = stockCommandService.seedIfEmpty(Map.of("A-100", 20, "C-300", 300));
        boolean second = stockCommandService.seedIfEmpty(Map.of("A-100", 20));

        // then
        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(onHand("A-100")).isEqualTo(20);
        assertThat(onHand("C-300")).isEqualTo(300);
    }

    // ---- 도우미 ----

    private ResponseEntity<ReceiptResponse> receive(
            String sku, String key, int quantity, String memo) {
        return receive(sku, key, quantity, memo, null);
    }

    private ResponseEntity<ReceiptResponse> receive(
            String sku, String key, int quantity, String memo, String traceId) {
        HttpHeaders headers = headers(key, true);
        if (traceId != null) {
            headers.add("X-Trace-Id", traceId);
        }
        return rest.exchange(
                "/stocks/" + sku + "/receipts",
                HttpMethod.POST,
                new HttpEntity<>(new ReceiveStockRequest(quantity, memo), headers),
                ReceiptResponse.class);
    }

    private ResponseEntity<ErrorResponse> receiveError(
            String sku, String key, String json, boolean withOperator) {
        return rest.exchange(
                "/stocks/" + sku + "/receipts",
                HttpMethod.POST,
                new HttpEntity<>(json, headers(key, withOperator)),
                ErrorResponse.class);
    }

    private static HttpHeaders headers(String key, boolean withOperator) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (key != null) {
            headers.add("Idempotency-Key", key);
        }
        if (withOperator) {
            headers.add("X-Operator-Id", "7");
        }
        return headers;
    }

    private List<ProductResponse> searchProducts(String q) {
        return rest.exchange(
                        "/products?q=" + q,
                        HttpMethod.GET,
                        null,
                        new ParameterizedTypeReference<List<ProductResponse>>() {})
                .getBody();
    }

    private int onHand(String sku) {
        return jdbc.queryForObject("SELECT on_hand FROM stock WHERE sku = ?", Integer.class, sku);
    }

    private int outboxCount() {
        return jdbc.queryForObject("SELECT count(*) FROM outbox", Integer.class);
    }

    /** stock-events 를 처음부터 읽어 이 입고의 StockReceived 를 찾을 때까지 기다림 (릴레이 0.5초 주기) */
    private EventEnvelope awaitStockEvent(long receiptId) {
        Map<String, Object> config =
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        String.join(",", kafka.getBootstrapServers()),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        "test-" + UUID.randomUUID(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest");
        List<EventEnvelope> found = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer =
                new KafkaConsumer<>(config, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(Topics.STOCK_EVENTS));
            await().atMost(Duration.ofSeconds(20))
                    .until(
                            () -> {
                                for (ConsumerRecord<String, String> record :
                                        consumer.poll(Duration.ofMillis(500))) {
                                    EventEnvelope e = envelopeReader.read(record);
                                    if (e.payload().path("receiptId").asLong() == receiptId) {
                                        found.add(e);
                                    }
                                }
                                return !found.isEmpty();
                            });
        }
        return found.get(0);
    }

    private int receiptCount() {
        return jdbc.queryForObject("SELECT count(*) FROM stock_receipt", Integer.class);
    }
}
