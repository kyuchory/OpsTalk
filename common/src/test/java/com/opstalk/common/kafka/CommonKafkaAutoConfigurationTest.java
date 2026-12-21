package com.opstalk.common.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;

/** Kafka 리스너 공통 오류 처리가 등록되고, 서비스가 직접 만든 핸들러가 있으면 물러난다. */
class CommonKafkaAutoConfigurationTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(CommonKafkaAutoConfiguration.class));

    @Test
    void 공통_오류_처리기를_등록한다() {
        // when & then
        runner.run(context -> assertThat(context).hasSingleBean(DefaultErrorHandler.class));
    }

    @Test
    void 서비스가_만든_오류_처리기가_있으면_그것을_쓴다() {
        // given: 서비스가 직접 만든 오류 처리기
        CommonErrorHandler custom = new DefaultErrorHandler();

        // when
        runner.withBean("customErrorHandler", CommonErrorHandler.class, () -> custom)
                .run(
                        context -> {
                            // then: 공통 처리기는 물러나고 서비스 것만 남음
                            assertThat(context).hasSingleBean(CommonErrorHandler.class);
                            assertThat(context.getBean(CommonErrorHandler.class)).isSameAs(custom);
                        });
    }
}
