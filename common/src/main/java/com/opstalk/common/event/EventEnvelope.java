package com.opstalk.common.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;

/**
 * 모든 이벤트를 감싸는 봉투. Kafka 에는 이 record 의 JSON 문자열을 보냅니다.
 *
 * <p>계약: docs/04-event-contract.md 2장. 필드를 바꾸면 문서와 {@code EventContractTest} 를 함께 고칩니다.
 *
 * @param eventId 중복 제거 기준. 발행 측이 outbox 저장 시 생성
 * @param eventType {@link EventTypes} 의 이름 (예: "OrderCreated")
 * @param schemaVersion 페이로드 구조 버전. 필드 추가는 그대로, 의미 변경·삭제는 +1
 * @param occurredAt 업무 변경 시각 (UTC)
 * @param aggregateType {@link AggregateTypes#ORDER} 또는 {@link AggregateTypes#STOCK}
 * @param aggregateId 주문 ID 또는 sku
 * @param traceId 처음 요청의 traceId. 이벤트 연쇄에도 그대로 전달
 * @param operatorId 작업을 실행한 운영자. 시스템 발생(타임아웃, 시뮬레이터)이면 null
 * @param payload 이벤트별 내용. {@link #payloadAs} 로 payload record 로 변환
 */
public record EventEnvelope(
        UUID eventId,
        String eventType,
        int schemaVersion,
        Instant occurredAt,
        String aggregateType,
        String aggregateId,
        String traceId,
        Long operatorId,
        JsonNode payload) {

    /** 현재 모든 이벤트의 페이로드 버전 */
    public static final int CURRENT_SCHEMA_VERSION = 1;

    /** payload 를 이벤트별 record 로 변환합니다. 예: {@code e.payloadAs(om, OrderCreatedPayload.class)} */
    public <T> T payloadAs(ObjectMapper objectMapper, Class<T> type) {
        return objectMapper.convertValue(payload, type);
    }
}
