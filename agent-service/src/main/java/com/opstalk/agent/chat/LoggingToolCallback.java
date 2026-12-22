package com.opstalk.agent.chat;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

/**
 * 모델이 도구를 부를 때 도구 이름과 인자를 남깁니다. 답이 틀렸을 때 모델이 무엇을 넣었는지 확인하려는 것 (docs/ai-eval.md 5.5). 인자는 품목·수량·주문
 * 번호·메모 정도라 그대로 남깁니다.
 */
@Slf4j
@RequiredArgsConstructor
class LoggingToolCallback implements ToolCallback {

    private final ToolCallback delegate;

    @Override
    public ToolDefinition getToolDefinition() {
        return delegate.getToolDefinition();
    }

    @Override
    public ToolMetadata getToolMetadata() {
        return delegate.getToolMetadata();
    }

    @Override
    public String call(String toolInput) {
        log(toolInput);
        return delegate.call(toolInput);
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        log(toolInput);
        return delegate.call(toolInput, toolContext);
    }

    private void log(String toolInput) {
        log.info("도구 호출 tool={} input={}", delegate.getToolDefinition().name(), toolInput);
    }
}
