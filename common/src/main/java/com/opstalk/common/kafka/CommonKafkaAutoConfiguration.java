package com.opstalk.common.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.opstalk.common.event.EventFormatException;
import com.opstalk.common.event.EventHeaders;
import com.opstalk.common.trace.TraceContext;
import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Kafka 리스너 공통 오류 처리 (docs/04 8장 규칙 3, docs/07 9장).
 *
 * <p>리스너가 예외를 던지면 1초 간격으로 3번 다시 시도하고, 그래도 실패하면 ERROR 로그를 남기고 다음 레코드로 넘어갑니다. DLQ 는 확장 범위입니다. Spring
 * Boot 가 이 빈을 모든 {@code @KafkaListener} 컨테이너에 연결합니다.
 *
 * <p>나머지 Kafka 기본값은 {@link KafkaDefaultsEnvironmentPostProcessor} 가 넣습니다.
 */
@AutoConfiguration(before = KafkaAutoConfiguration.class)
@ConditionalOnClass(DefaultErrorHandler.class)
public class CommonKafkaAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(CommonKafkaAutoConfiguration.class);

    static final long RETRY_INTERVAL_MS = 1000L;
    static final long MAX_RETRIES = 3L;

    @Bean
    @ConditionalOnMissingBean(CommonErrorHandler.class)
    public DefaultErrorHandler kafkaErrorHandler() {
        DefaultErrorHandler handler =
                new DefaultErrorHandler(
                        CommonKafkaAutoConfiguration::logFinalFailure,
                        new FixedBackOff(RETRY_INTERVAL_MS, MAX_RETRIES));
        // 형식이 틀린 메시지는 다시 읽어도 똑같이 실패하므로 재시도하지 않음
        handler.addNotRetryableExceptions(
                EventFormatException.class, JsonProcessingException.class);
        return handler;
    }

    private static void logFinalFailure(ConsumerRecord<?, ?> record, Exception e) {
        try (var ignored = TraceContext.open(traceIdOf(record))) {
            log.error(
                    "이벤트 처리 최종 실패 topic={} partition={} offset={} key={} value={}",
                    record.topic(),
                    record.partition(),
                    record.offset(),
                    record.key(),
                    record.value(),
                    e);
        }
    }

    private static String traceIdOf(ConsumerRecord<?, ?> record) {
        Header header = record.headers().lastHeader(EventHeaders.TRACE_ID);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }
}
