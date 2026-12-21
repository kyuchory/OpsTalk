package com.opstalk.agent.conversation;

/** message.content (JSONB). 지금은 텍스트만, 도구 기록 등은 필드를 추가합니다. */
public record MessageContent(String text) {}
