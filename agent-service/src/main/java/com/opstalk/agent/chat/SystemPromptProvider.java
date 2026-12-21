package com.opstalk.agent.chat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * 시스템 프롬프트 (docs/08 5장). {@code prompts/system-prompt.txt} 를 시작할 때 한 번 읽습니다.
 *
 * <p>요청마다 같은 글자 그대로 보냅니다. 시각 같은 바뀌는 값을 넣으면 프롬프트 캐시가 매번 깨집니다.
 */
@Component
public class SystemPromptProvider {

    private static final String PATH = "prompts/system-prompt.txt";

    private final String prompt;

    public SystemPromptProvider() {
        try {
            this.prompt =
                    new ClassPathResource(PATH).getContentAsString(StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException("시스템 프롬프트를 읽을 수 없습니다: " + PATH, e);
        }
    }

    public String get() {
        return prompt;
    }
}
