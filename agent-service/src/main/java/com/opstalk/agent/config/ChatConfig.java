package com.opstalk.agent.config;

import java.time.Clock;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.model.anthropic.autoconfigure.AnthropicChatProperties;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ChatConfig {

    @Bean
    ChatClient chatClient(ChatClient.Builder builder) {
        return builder.build();
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * Spring AI 1.0 은 설정하지 않아도 temperature 0.8 을 보냅니다. 최근 Claude 모델(예: claude-sonnet-5-5)은 기본값이 아닌
     * temperature 를 400 으로 거절하므로 보내지 않게 비웁니다. yml 로는 "값 없음"을 지정할 수 없어 코드로 처리합니다.
     */
    @Bean
    static BeanPostProcessor omitAnthropicTemperature() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof AnthropicChatProperties properties) {
                    properties.getOptions().setTemperature(null);
                }
                return bean;
            }
        };
    }
}
