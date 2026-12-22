package com.opstalk.common.kafka;

import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * 모든 서비스의 Kafka 기본값 (docs/07 9장). 서비스 yml 에는 {@code bootstrap-servers} 와 {@code consumer.group-id}
 * 만 둡니다.
 *
 * <p>가장 낮은 우선순위로 넣으므로, 서비스 yml·환경 변수에 같은 키가 있으면 그 값이 이깁니다.
 */
public class KafkaDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "opstalkKafkaDefaults";

    static final Map<String, Object> DEFAULTS =
            Map.of(
                    // 브로커 기록 확인 후 성공 + 재시도 시 브로커 측 중복 방지
                    "spring.kafka.producer.acks", "all",
                    "spring.kafka.producer.properties.enable.idempotence", "true",
                    // 처리 끝난 뒤에만 커밋, 레코드 하나 성공할 때마다 커밋
                    "spring.kafka.consumer.enable-auto-commit", "false",
                    "spring.kafka.listener.ack-mode", "record",
                    // 리스너 스레드 = 토픽 파티션 수(3). 한 파티션은 한 스레드만 읽으므로 같은 키(주문 ID) 순서는
                    // 그대로이고, 다른 주문만 동시에 처리된다 (docs/07 9장, docs/performance.md 6장)
                    "spring.kafka.listener.concurrency", "3",
                    // 새 컨슈머 그룹은 처음부터 (readModel 재구축, docs/09 6장)
                    "spring.kafka.consumer.auto-offset-reset", "earliest");

    @Override
    public void postProcessEnvironment(
            ConfigurableEnvironment environment, SpringApplication application) {
        environment
                .getPropertySources()
                .addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, DEFAULTS));
    }
}
