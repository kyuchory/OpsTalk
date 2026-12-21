package com.opstalk.agent.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * @param clientMessageId 화면이 만든 메시지 ID. 같은 값이 다시 오면 처리하지 않음 (전송 연타 방지)
 */
public record SendMessageRequest(
        @NotBlank @Size(max = 2000) String text,
        @NotBlank @Size(max = 64) String clientMessageId) {}
