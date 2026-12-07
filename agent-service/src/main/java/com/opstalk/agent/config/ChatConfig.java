package com.opstalk.agent.config;

import com.opstalk.agent.tools.AgentTools;
import java.time.Clock;
import java.util.List;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ChatConfig {

    /** {@link AgentTools} 를 구현한 빈의 {@code @Tool} 메서드를 모든 채팅 요청에 등록 */
    @Bean
    ChatClient chatClient(ChatClient.Builder builder, List<AgentTools> tools) {
        return builder.defaultTools(tools.toArray()).build();
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
