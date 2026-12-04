package com.opstalk.common.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.common.inbox.InboxAutoConfiguration;
import com.opstalk.common.inbox.InboxGuard;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** outbox 는 켠 서비스(주문·재고)에만, inbox 는 DB 를 쓰는 서비스 전부에 붙는다. DB·Kafka 연결 없이 빈 구성만 확인합니다. */
class OutboxAutoConfigurationTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner()
                    .withConfiguration(
                            AutoConfigurations.of(
                                    OutboxAutoConfiguration.class, InboxAutoConfiguration.class))
                    .withUserConfiguration(InfraBeans.class);

    @Test
    void 설정을_켜지_않으면_outbox_빈이_없다() {
        // when: opstalk.outbox.enabled 없이 기동
        runner.run(
                context -> {
                    // then: inbox 만 있음
                    assertThat(context).doesNotHaveBean(OutboxAppender.class);
                    assertThat(context).doesNotHaveBean(OutboxRelay.class);
                    assertThat(context).doesNotHaveBean(OutboxCleanupScheduler.class);
                    assertThat(context).hasSingleBean(InboxGuard.class);
                });
    }

    @Test
    void 설정을_켜면_outbox_기록_발행_정리가_붙는다() {
        // when
        runner.withPropertyValues("opstalk.outbox.enabled=true")
                .run(
                        context -> {
                            // then: 빈 3개와 기본 설정값
                            assertThat(context).hasSingleBean(OutboxAppender.class);
                            assertThat(context).hasSingleBean(OutboxRelay.class);
                            assertThat(context).hasSingleBean(OutboxCleanupScheduler.class);
                            OutboxProperties properties = context.getBean(OutboxProperties.class);
                            assertThat(properties.batchSize()).isEqualTo(100);
                            assertThat(properties.retention()).hasDays(7);
                        });
    }

    /** 서비스에서는 Spring Boot 자동 설정이 만드는 빈. 연결은 하지 않음 */
    @Configuration(proxyBeanMethods = false)
    static class InfraBeans {

        private final SimpleDriverDataSource dataSource = new SimpleDriverDataSource();

        @Bean
        JdbcTemplate jdbcTemplate() {
            return new JdbcTemplate(dataSource);
        }

        @Bean
        TransactionTemplate transactionTemplate() {
            return new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        }

        @Bean
        KafkaTemplate<String, String> kafkaTemplate() {
            return new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(Map.of()));
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }
    }
}
