package com.opstalk.order.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.Topics;
import com.opstalk.common.event.payload.OrderCreatedPayload;
import com.opstalk.common.event.type.CustomerGrade;
import com.opstalk.common.event.type.OrderChannel;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.idempotency.IdempotencyExecutor;
import com.opstalk.common.web.ErrorResponse;
import com.opstalk.common.web.OperatorContext;
import com.opstalk.order.KafkaTestContainer;
import com.opstalk.order.PostgresTestContainer;
import com.opstalk.order.api.response.OrderAcceptedResponse;
import com.opstalk.order.domain.Customer;
import com.opstalk.order.domain.Order;
import com.opstalk.order.infra.CustomerRepository;
import com.opstalk.order.infra.OrderRepository;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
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
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 주문 등록 API (docs/06 3장). 07b 완료 기준: 등록 → 202 + order-events 에 OrderCreated · 같은 키 2회 → 1건 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresTestContainer.class, KafkaTestContainer.class})
@ActiveProfiles("test")
class OrderCreateIntegrationTest {

    @Autowired TestRestTemplate rest;
    @Autowired JdbcTemplate jdbc;
    @Autowired OrderRepository orders;
    @Autowired CustomerRepository customers;
    @Autowired KafkaConnectionDetails kafka;
    @Autowired EnvelopeReader envelopeReader;
    @Autowired ObjectMapper objectMapper;

    Customer priority; // OO상사 (V2 시드)

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM orders");
        jdbc.update("DELETE FROM idempotency_record");
        priority =
                customers.findAll().stream()
                        .filter(c -> c.getName().equals("OO상사"))
                        .findFirst()
                        .orElseThrow();
    }

    @Test
    void 등록하면_202_PENDING_이고_스냅샷과_함께_저장된다() {
        // when
        ResponseEntity<OrderAcceptedResponse> res =
                create(
                        newKey(),
                        request(priority.getCustomerId(), 30),
                        OrderAcceptedResponse.class);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(202);
        assertThat(res.getBody().status()).isEqualTo(OrderStatus.PENDING);
        Order saved = orders.findById(res.getBody().orderId()).orElseThrow();
        assertThat(saved.getCustomerName()).isEqualTo("OO상사");
        assertThat(saved.getProductName()).isEqualTo("무선 바코드 스캐너");
        assertThat(saved.getQuantity()).isEqualTo(30);
        assertThat(saved.getCreatedBy()).isEqualTo(1L);
        assertThat(saved.getPendingSince()).isEqualTo(saved.getCreatedAt());
        assertThat(res.getBody().createdAt()).isEqualTo(saved.getCreatedAt());
    }

    @Test
    void 등록하면_OrderCreated가_거래처_등급과_함께_order_events로_발행된다() {
        // when
        long orderId =
                create(newKey(), request(priority.getCustomerId(), 30), OrderAcceptedResponse.class)
                        .getBody()
                        .orderId();

        // then: 키 = orderId, 봉투·페이로드가 docs/04 4장 OrderCreated 와 같음
        ConsumerRecord<String, String> record = awaitOrderEvent(orderId);
        assertThat(record.key()).isEqualTo(String.valueOf(orderId));
        EventEnvelope event = envelopeReader.read(record);
        assertThat(event.eventType()).isEqualTo(EventTypes.ORDER_CREATED);
        assertThat(event.aggregateId()).isEqualTo(String.valueOf(orderId));
        assertThat(event.operatorId()).isEqualTo(1L);
        Order saved = orders.findById(orderId).orElseThrow();
        assertThat(event.payloadAs(objectMapper, OrderCreatedPayload.class))
                .isEqualTo(
                        new OrderCreatedPayload(
                                orderId,
                                priority.getCustomerId(),
                                "OO상사",
                                CustomerGrade.PRIORITY,
                                "A-100",
                                "무선 바코드 스캐너",
                                30,
                                OrderChannel.MANUAL,
                                saved.getCreatedAt()));
    }

    @Test
    void 같은_키로_두_번_등록하면_주문과_이벤트는_1건이고_같은_응답을_돌려준다() {
        // given
        String key = newKey();
        Map<String, Object> body = request(priority.getCustomerId(), 30);

        // when
        ResponseEntity<OrderAcceptedResponse> first =
                create(key, body, OrderAcceptedResponse.class);
        ResponseEntity<OrderAcceptedResponse> second =
                create(key, body, OrderAcceptedResponse.class);

        // then
        assertThat(second.getStatusCode().value()).isEqualTo(202);
        assertThat(second.getBody()).isEqualTo(first.getBody());
        assertThat(second.getHeaders().getFirst(IdempotencyExecutor.REPLAYED_HEADER))
                .isEqualTo("true");
        assertThat(orders.count()).isEqualTo(1);
        assertThat(outboxCount(first.getBody().orderId())).isEqualTo(1);
    }

    @Test
    void 운영자_헤더가_없는_외부_채널_주문은_등록자가_null이다() {
        // given: 시뮬레이터 요청 (X-Operator-Id 없음)
        Map<String, Object> body = request(priority.getCustomerId(), 5);
        body.put("channel", "EXTERNAL");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(IdempotencyExecutor.HEADER, newKey());

        // when
        ResponseEntity<OrderAcceptedResponse> res =
                rest.postForEntity(
                        "/orders", new HttpEntity<>(body, headers), OrderAcceptedResponse.class);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(202);
        Order saved = orders.findById(res.getBody().orderId()).orElseThrow();
        assertThat(saved.getChannel()).isEqualTo(OrderChannel.EXTERNAL);
        assertThat(saved.getCreatedBy()).isNull();
    }

    @Test
    void 수동_주문인데_운영자_헤더가_없으면_401_UNAUTHENTICATED_이고_아무것도_남지_않는다() {
        // given: MANUAL 인데 X-Operator-Id 없음
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(IdempotencyExecutor.HEADER, newKey());

        // when
        ResponseEntity<ErrorResponse> res =
                rest.postForEntity(
                        "/orders",
                        new HttpEntity<>(request(priority.getCustomerId(), 5), headers),
                        ErrorResponse.class);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(401);
        assertThat(res.getBody().code()).isEqualTo("UNAUTHENTICATED");
        assertThat(orders.count()).isZero();
    }

    @Test
    void 없는_거래처면_404_CUSTOMER_NOT_FOUND_이고_아무것도_남지_않는다() {
        // when
        ResponseEntity<ErrorResponse> res =
                create(newKey(), request(999_999L, 30), ErrorResponse.class);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(404);
        assertThat(res.getBody().code()).isEqualTo("CUSTOMER_NOT_FOUND");
        assertThat(orders.count()).isZero();
    }

    @Test
    void 수량이_0이면_400_VALIDATION_FAILED() {
        // when
        ResponseEntity<ErrorResponse> res =
                create(newKey(), request(priority.getCustomerId(), 0), ErrorResponse.class);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(res.getBody().code()).isEqualTo("VALIDATION_FAILED");
        assertThat(orders.count()).isZero();
    }

    @Test
    void 멱등성_키가_없으면_400_IDEMPOTENCY_KEY_REQUIRED() {
        // when
        ResponseEntity<ErrorResponse> res =
                create(null, request(priority.getCustomerId(), 30), ErrorResponse.class);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(res.getBody().code()).isEqualTo("IDEMPOTENCY_KEY_REQUIRED");
        assertThat(orders.count()).isZero();
    }

    private <T> ResponseEntity<T> create(String key, Map<String, Object> body, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(OperatorContext.HEADER, "1");
        if (key != null) {
            headers.set(IdempotencyExecutor.HEADER, key);
        }
        return rest.postForEntity("/orders", new HttpEntity<>(body, headers), type);
    }

    private static Map<String, Object> request(long customerId, int quantity) {
        Map<String, Object> body = new HashMap<>();
        body.put("customerId", customerId);
        body.put("sku", "A-100");
        body.put("productName", "무선 바코드 스캐너");
        body.put("quantity", quantity);
        body.put("channel", "MANUAL");
        return body;
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private int outboxCount(long orderId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM outbox WHERE message_key = ?",
                Integer.class,
                String.valueOf(orderId));
    }

    /** order-events 를 처음부터 읽어 이 주문의 이벤트를 찾을 때까지 기다림 (릴레이 0.5초 주기) */
    private ConsumerRecord<String, String> awaitOrderEvent(long orderId) {
        Map<String, Object> config =
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        String.join(",", kafka.getBootstrapServers()),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        "test-" + UUID.randomUUID(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest");
        List<ConsumerRecord<String, String>> found = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer =
                new KafkaConsumer<>(config, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(Topics.ORDER_EVENTS));
            await().atMost(Duration.ofSeconds(20))
                    .until(
                            () -> {
                                for (ConsumerRecord<String, String> record :
                                        consumer.poll(Duration.ofMillis(500))) {
                                    if (record.key().equals(String.valueOf(orderId))) {
                                        found.add(record);
                                    }
                                }
                                return !found.isEmpty();
                            });
        }
        return found.get(0);
    }
}
