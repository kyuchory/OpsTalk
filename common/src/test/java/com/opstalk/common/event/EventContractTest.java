package com.opstalk.common.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.common.ContractDocs;
import com.opstalk.common.event.payload.StockReservedPayload;
import com.opstalk.common.event.type.CancelReason;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * 코드의 이벤트 계약이 docs/04-event-contract.md 의 예시 JSON 과 같은지 검사합니다.
 *
 * <p>문서와 record 중 한쪽만 바뀌면 이 테스트가 실패합니다. 둘을 같은 PR 에서 함께 고치세요.
 */
class EventContractTest {

    private static final ObjectMapper JSON = EventJson.newObjectMapper();
    private static final Snapshot SNAP = Snapshot.of(70, 20, 42);

    static Stream<Arguments> 모든_이벤트() {
        Map<String, Supplier<EventEnvelope>> fixtures =
                Map.ofEntries(
                        Map.entry(
                                EventTypes.ORDER_CREATED,
                                () -> EventFixtures.orderCreated(1023L, "A-100", 30)),
                        Map.entry(
                                EventTypes.ORDER_RETRY_REQUESTED,
                                () -> EventFixtures.orderRetryRequested(1023L, "A-100", 30, 1)),
                        Map.entry(
                                EventTypes.ORDER_CONFIRMED,
                                () -> EventFixtures.orderConfirmed(1023L, "A-100", 30)),
                        Map.entry(
                                EventTypes.ORDER_STOCK_SHORT,
                                () ->
                                        EventFixtures.orderStockShort(
                                                1023L,
                                                "A-100",
                                                30,
                                                StockShortReason.INSUFFICIENT,
                                                3)),
                        Map.entry(
                                EventTypes.ORDER_CANCELLED,
                                () ->
                                        EventFixtures.orderCancelled(
                                                1023L,
                                                "A-100",
                                                30,
                                                OrderStatus.CONFIRMED,
                                                CancelReason.OPERATOR)),
                        Map.entry(
                                EventTypes.ORDER_SHIPPED,
                                () -> EventFixtures.orderShipped(1023L, "A-100", 30)),
                        Map.entry(
                                EventTypes.STOCK_RESERVED,
                                () -> EventFixtures.stockReserved(1023L, "A-100", 30, SNAP)),
                        Map.entry(
                                EventTypes.STOCK_RESERVE_FAILED,
                                () ->
                                        EventFixtures.stockReserveFailed(
                                                1023L,
                                                "A-100",
                                                30,
                                                StockShortReason.INSUFFICIENT,
                                                3)),
                        Map.entry(
                                EventTypes.STOCK_RELEASED,
                                () -> EventFixtures.stockReleased(1023L, "A-100", 30, SNAP)),
                        Map.entry(
                                EventTypes.STOCK_SHIPPED,
                                () -> EventFixtures.stockShipped(1023L, "A-100", 30, SNAP)),
                        Map.entry(
                                EventTypes.STOCK_RECEIVED,
                                () -> EventFixtures.stockReceived(12L, "A-100", 50, SNAP)));
        return fixtures.entrySet().stream().map(e -> Arguments.of(e.getKey(), e.getValue()));
    }

    @Test
    void 이벤트_이름은_문서의_11개와_같다() throws Exception {
        assertThat(ContractDocs.eventNames())
                .containsExactlyInAnyOrderElementsOf(constants(EventTypes.class));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("모든_이벤트")
    void 페이로드_필드는_문서_예시와_같다(String eventType, Supplier<EventEnvelope> fixture) throws Exception {
        EventEnvelope envelope = fixture.get();
        JsonNode documented = ContractDocs.eventExample(eventType);

        assertThat(envelope.eventType()).isEqualTo(eventType);
        assertThat(fieldPaths(envelope.payload(), ""))
                .as("%s 페이로드 필드 (docs/04)", eventType)
                .isEqualTo(fieldPaths(documented, ""));
    }

    @Test
    void 봉투_필드는_문서_예시와_같다() throws Exception {
        JsonNode written =
                JSON.readTree(EventFixtures.toJson(EventFixtures.orderShipped(1L, "A-100", 1)));

        assertThat(fieldPaths(written, ""))
                .isEqualTo(fieldPaths(ContractDocs.envelopeExample(), ""));
        assertThat(written.get("occurredAt").isTextual()).as("시간은 ISO-8601 문자열").isTrue();
    }

    @Test
    void 봉투를_JSON으로_보냈다가_읽으면_같은_값이다() {
        EnvelopeReader reader = new EnvelopeReader(JSON);
        EventEnvelope sent = EventFixtures.stockReserved(1023L, "A-100", 30, SNAP);

        EventEnvelope received = reader.read(EventFixtures.toJson(sent));

        // payload(JsonNode)는 숫자 노드 타입(Int/Long)이 달라질 수 있어 record 로 바꿔 비교
        assertThat(received).usingRecursiveComparison().ignoringFields("payload").isEqualTo(sent);
        assertThat(reader.payload(received, StockReservedPayload.class))
                .isEqualTo(reader.payload(sent, StockReservedPayload.class));
    }

    @Test
    void 모르는_필드가_있어도_읽는다() {
        String json =
                EventFixtures.toJson(EventFixtures.orderShipped(1L, "A-100", 1))
                        .replaceFirst("\\{", "{\"newField\":1,");

        assertThat(new EnvelopeReader(JSON).read(json).eventType())
                .isEqualTo(EventTypes.ORDER_SHIPPED);
    }

    /** JSON 의 필드 경로 집합. 예: orderId, snapshot.onHand */
    static TreeSet<String> fieldPaths(JsonNode node, String prefix) {
        TreeSet<String> paths = new TreeSet<>();
        for (Map.Entry<String, JsonNode> field : node.properties()) {
            String path = prefix + field.getKey();
            paths.add(path);
            if (field.getValue().isObject() && !field.getKey().equals("payload")) {
                paths.addAll(fieldPaths(field.getValue(), path + "."));
            }
        }
        return paths;
    }

    static TreeSet<String> constants(Class<?> type) throws IllegalAccessException {
        TreeSet<String> values = new TreeSet<>();
        for (var f : type.getFields()) {
            values.add((String) f.get(null));
        }
        return values;
    }
}
