package com.opstalk.stock;

import com.opstalk.common.event.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/** 테스트용 Kafka (compose 와 같은 apache/kafka:3.8.0, KRaft). 토픽은 리스너가 뜨기 전에 미리 만듦 */
@TestConfiguration(proxyBeanMethods = false)
public class KafkaTestContainer {

    @Bean
    @ServiceConnection
    KafkaContainer kafka() {
        return new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));
    }

    @Bean
    NewTopic orderEvents() {
        return new NewTopic(Topics.ORDER_EVENTS, 3, (short) 1);
    }

    @Bean
    NewTopic stockEvents() {
        return new NewTopic(Topics.STOCK_EVENTS, 3, (short) 1);
    }
}
