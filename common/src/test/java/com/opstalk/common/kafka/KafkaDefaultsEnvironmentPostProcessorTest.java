package com.opstalk.common.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/** Kafka 기본값은 모든 서비스에 들어가고, 서비스 설정이 있으면 그 값이 이긴다 (docs/07 9장). */
class KafkaDefaultsEnvironmentPostProcessorTest {

    private final KafkaDefaultsEnvironmentPostProcessor processor =
            new KafkaDefaultsEnvironmentPostProcessor();

    @Test
    void 서비스_설정이_없으면_공통_기본값을_쓴다() {
        // given
        StandardEnvironment environment = new StandardEnvironment();

        // when
        processor.postProcessEnvironment(environment, new SpringApplication());

        // then
        assertThat(environment.getProperty("spring.kafka.producer.acks")).isEqualTo("all");
        assertThat(environment.getProperty("spring.kafka.producer.properties.enable.idempotence"))
                .isEqualTo("true");
        assertThat(environment.getProperty("spring.kafka.consumer.enable-auto-commit"))
                .isEqualTo("false");
        assertThat(environment.getProperty("spring.kafka.listener.ack-mode")).isEqualTo("record");
        assertThat(environment.getProperty("spring.kafka.listener.concurrency")).isEqualTo("3");
        assertThat(environment.getProperty("spring.kafka.consumer.auto-offset-reset"))
                .isEqualTo("earliest");
    }

    @Test
    void 서비스가_같은_키를_설정하면_서비스_값이_이긴다() {
        // given: 서비스 yml 에 latest 로 설정
        StandardEnvironment environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .addFirst(
                        new MapPropertySource(
                                "service",
                                Map.of("spring.kafka.consumer.auto-offset-reset", "latest")));

        // when
        processor.postProcessEnvironment(environment, new SpringApplication());

        // then
        assertThat(environment.getProperty("spring.kafka.consumer.auto-offset-reset"))
                .isEqualTo("latest");
    }
}
