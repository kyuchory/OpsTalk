package com.opstalk.agent.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.opstalk.agent.config.FollowUpProperties;
import com.opstalk.agent.config.PolicyProperties;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.transaction.PlatformTransactionManager;
import reactor.core.publisher.Flux;

/** 후속 제안의 OpenAI 호출은 느려도 전체 시간 제한 안에 끝나야 합니다 (확인 응답이 매달리지 않게, docs/08 7.3.1). */
@Timeout(10)
class FollowUpTimeoutTest {

    final FollowUpProperties properties =
            new FollowUpProperties(true, Duration.ofMillis(500), Duration.ofMillis(500), null);

    @Test
    void 조각이_조금씩_계속_와도_전체_시간을_넘으면_기본_문장을_쓴다() {
        ChatModel slow = mock(ChatModel.class);
        // 조각 간격(100ms)은 제한보다 짧지만 끝나는 데 3초
        when(slow.stream(any(Prompt.class)))
                .thenReturn(
                        Flux.interval(Duration.ofMillis(100))
                                .take(30)
                                .map(
                                        n ->
                                                new ChatResponse(
                                                        List.of(
                                                                new Generation(
                                                                        new AssistantMessage(
                                                                                "가"))))));

        String text =
                new FollowUpWriter(slow, properties)
                        .write(
                                new FollowUpWriter.Facts(
                                        "B-200 30개", List.of("주문 1"), List.of(), null, null));

        assertThat(text).isEqualTo("입고로 보류 주문 1건을 처리할 수 있습니다. 재처리할까요?");
    }

    @Test
    void 정책_검색이_시간을_넘으면_근거_없이_진행한다() {
        VectorStore slow = mock(VectorStore.class);
        when(slow.similaritySearch(any(SearchRequest.class)))
                .thenAnswer(
                        i -> {
                            Thread.sleep(30_000);
                            return List.of();
                        });
        FollowUpProposer proposer =
                new FollowUpProposer(
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        slow,
                        new PolicyProperties(false, 4, 0.35, null, null, null, null),
                        properties,
                        null,
                        mock(PlatformTransactionManager.class));

        assertThat(proposer.searchPolicy()).isEmpty();
    }
}
