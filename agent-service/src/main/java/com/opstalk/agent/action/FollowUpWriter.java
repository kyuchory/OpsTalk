package com.opstalk.agent.action;

import com.opstalk.agent.config.FollowUpProperties;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;

/**
 * 후속 제안 안내 문장 (docs/08 7.3 4단계). 카드에 담을 주문은 코드가 이미 골랐고, LLM 은 운영자에게 보낼 설명만 씁니다.
 *
 * <p>LLM 이 실패하거나 {@code agent.follow-up.message-timeout} 안에 끝나지 않으면 정해 둔 문장을 씁니다. 입고는 이미 끝났으므로 문장
 * 때문에 확인 응답이 실패하면 안 됩니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FollowUpWriter {

    private static final String INSTRUCTION =
            """
            너는 재고·주문 운영 도우미다. 운영자가 방금 입고를 확인했고, 그 입고로 처리할 수 있는 보류 주문의 재처리 카드가 화면에 함께 표시된다.
            아래 사실만으로 운영자에게 보낼 안내를 한국어 2~3문장으로 쓴다.
            - 주문 번호·수량·품목은 주어진 그대로 쓰고 새로 지어내지 않는다.
            - 정책 근거가 있으면 어떤 순서로 골랐는지 한 문장으로 설명한다. 없으면 정책을 지어내지 않는다.
            - 카드에서 확인해야 실행된다. "처리했다", "재처리했다"처럼 이미 한 것처럼 말하지 않는다.
            - 마크다운·목록 없이 문장만 쓰고, 마지막은 "재처리할까요?"로 끝낸다.\
            """;

    private final ChatModel chatModel;
    private final FollowUpProperties properties;

    /** 상황 설명. LLM 에 그대로 넘기고, 실패하면 정해 둔 문장을 만드는 데 씀 */
    public record Facts(
            String received,
            List<String> cardItems,
            List<String> skipped,
            String policyTitle,
            String policyText) {}

    public String write(Facts facts) {
        try {
            String text = ask(facts);
            if (text != null && !text.isBlank()) {
                return text.strip();
            }
            log.warn("후속 제안 문장이 비어 있어 기본 문장 사용");
        } catch (RuntimeException e) {
            // API 키·프롬프트는 남기지 않음 (docs/14)
            log.warn("후속 제안 문장 생성 실패, 기본 문장 사용 cause={}", e.toString());
        }
        return fallback(facts);
    }

    private String ask(Facts facts) {
        Prompt prompt =
                new Prompt(
                        List.of(new SystemMessage(INSTRUCTION), new UserMessage(describe(facts))));
        // 채팅과 같은 스트리밍 호출로 모아 받음. 시간 제한을 넘으면 예외 → 기본 문장
        return chatModel.stream(prompt)
                .flatMapIterable(r -> r.getResults())
                // Reactor 의 map 은 null 을 돌려줄 수 없음. 끝 조각(finish_reason 만)은 글자가 없으므로 빈 문자열로
                .map(FollowUpWriter::text)
                .collect(Collectors.joining())
                // 모은 뒤에 걸어야 전체 시간 제한. Flux 에 걸면 조각 사이 간격만 봄
                .timeout(properties.messageTimeout())
                .block();
    }

    private static String text(Generation generation) {
        AssistantMessage output = generation.getOutput();
        return output == null || output.getText() == null ? "" : output.getText();
    }

    static String describe(Facts facts) {
        StringBuilder s = new StringBuilder();
        s.append("입고: ").append(facts.received()).append('\n');
        s.append("재처리 카드 항목 (이 순서):\n");
        facts.cardItems().forEach(i -> s.append("- ").append(i).append('\n'));
        if (!facts.skipped().isEmpty()) {
            s.append("이번에 넣지 않은 보류 주문:\n");
            facts.skipped().forEach(i -> s.append("- ").append(i).append('\n'));
        }
        if (facts.policyText() != null) {
            s.append("정책 근거 (")
                    .append(facts.policyTitle())
                    .append("):\n")
                    .append(facts.policyText())
                    .append('\n');
        }
        return s.toString();
    }

    /** LLM 없이 쓰는 문장 (06 6장 예시와 같은 꼴) */
    static String fallback(Facts facts) {
        String text = "입고로 보류 주문 %d건을 처리할 수 있습니다.".formatted(facts.cardItems().size());
        if (!facts.skipped().isEmpty()) {
            text += " 가용 재고가 모자란 %d건은 이번에 넣지 않았습니다.".formatted(facts.skipped().size());
        }
        return text + " 재처리할까요?";
    }
}
