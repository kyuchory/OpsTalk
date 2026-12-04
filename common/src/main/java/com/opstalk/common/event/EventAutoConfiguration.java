package com.opstalk.common.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.context.annotation.Bean;

/** common 을 의존하는 모든 서비스에 {@link EnvelopeReader} 빈을 등록합니다. */
@AutoConfiguration(after = JacksonAutoConfiguration.class)
@ConditionalOnClass(name = "org.apache.kafka.clients.consumer.ConsumerRecord")
public class EventAutoConfiguration {

    @Bean
    @ConditionalOnBean(ObjectMapper.class)
    @ConditionalOnMissingBean
    public EnvelopeReader envelopeReader(ObjectMapper objectMapper) {
        return new EnvelopeReader(objectMapper);
    }
}
