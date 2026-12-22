package com.opstalk.agent.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.opstalk.agent.config.PolicyProperties;
import com.opstalk.agent.rag.PolicySearch.Hit;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

/** LLM 재순위 응답 해석 (docs/ai-eval.md 4장) */
class PolicyRerankerTest {

    static final List<Hit> CANDIDATES =
            List.of(
                    new Hit("policy-02", "출고·취소 규칙", "6. 시간 초과", "...", 0.6),
                    new Hit("policy-01", "재고 부족 처리 기준", "1. 보류", "...", 0.44),
                    new Hit("policy-03", "거래처 등급", "1. 우선 거래처", "...", 0.3));

    ChatModel chatModel = mock(ChatModel.class);
    PolicyReranker reranker =
            new PolicyReranker(
                    chatModel, new PolicyProperties(false, 4, 0.35, null, null, null, null));

    @Test
    void 고른_번호를_순서대로_0부터_위치로_돌려준다() {
        answer("[2, 1]");

        assertThat(reranker.choose("보류 주문은 자동 취소돼?", CANDIDATES)).containsExactly(1, 0);
    }

    @Test
    void 범위_밖_번호와_중복은_버린다() {
        answer("관련: [3, 9, 3, 0]");

        assertThat(reranker.choose("우선 거래처?", CANDIDATES)).containsExactly(2);
    }

    @Test
    void 빈_배열이면_관련_조각_없음이다() {
        answer("[]");

        assertThat(reranker.choose("환율 알려줘", CANDIDATES)).isEmpty();
    }

    @Test
    void 배열이_없거나_호출이_실패하면_null_이라_하이브리드로_대신한다() {
        answer("잘 모르겠어요");
        assertThat(reranker.choose("질문", CANDIDATES)).isNull();

        when(chatModel.call(any(Prompt.class)))
                .thenThrow(new IllegalStateException("server error"));
        assertThat(reranker.choose("질문", CANDIDATES)).isNull();
    }

    @Test
    void 시간_한도를_넘으면_null_이다() {
        PolicyReranker quick =
                new PolicyReranker(
                        chatModel,
                        new PolicyProperties(
                                false, 4, 0.35, null, null, null, Duration.ofMillis(100)));
        when(chatModel.call(any(Prompt.class)))
                .thenAnswer(
                        inv -> {
                            Thread.sleep(2_000);
                            return null;
                        });

        assertThat(quick.choose("질문", CANDIDATES)).isNull();
    }

    private void answer(String text) {
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(text)))));
    }
}
