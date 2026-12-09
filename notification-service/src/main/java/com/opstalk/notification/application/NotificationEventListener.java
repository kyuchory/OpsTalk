package com.opstalk.notification.application;

import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.Topics;
import com.opstalk.common.trace.TraceContext;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * 주문·재고 이벤트를 모두 구독합니다 (그룹 notification-service, docs/04 7장). 봉투를 풀어 넘기기만 합니다 (docs/14 3.3).
 *
 * <p>처리 중 예외가 나면 공통 에러 핸들러가 1초 간격 3번 재시도 후 로그로 남깁니다. 알림 서비스가 멈춰도 오프셋이 그대로라 재시작하면 이어서 받습니다 (docs/05
 * 8장).
 */
@Component
@RequiredArgsConstructor
public class NotificationEventListener {

    private final EnvelopeReader envelopeReader;
    private final NotificationService notificationService;

    @KafkaListener(topics = {Topics.ORDER_EVENTS, Topics.STOCK_EVENTS})
    public void listen(ConsumerRecord<String, String> record) {
        EventEnvelope envelope = envelopeReader.read(record);
        try (var ignored = TraceContext.open(envelope.traceId())) {
            notificationService.handle(envelope);
        }
    }
}
