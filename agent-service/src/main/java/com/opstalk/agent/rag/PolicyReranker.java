package com.opstalk.agent.rag;

import com.opstalk.agent.config.PolicyProperties;
import com.opstalk.agent.rag.PolicySearch.Hit;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** 하이브리드 검색 후보 중 질문에 실제로 답하는 조각을 LLM 이 골라 순서를 매깁니다 ({@link PolicySearch.Mode#HYBRID_RERANK}) */
@Slf4j
@Component
@RequiredArgsConstructor
public class PolicyReranker {

    private static final String INSTRUCTION =
            """
            너는 사내 운영 정책 문서 검색의 재순위기다.
            질문과 번호 붙은 정책 조각들이 주어진다. 질문에 답하는 데 직접 필요한 조각의 번호만 관련 높은 순서로 골라라.
            관련 조각이 없으면 빈 배열을 돌려준다. 질문이 정책·규칙·용어·대응 절차와 무관하면(잡담, 날씨, 사내 다른 업무) 빈 배열이다.
            답은 JSON 배열 하나만 쓴다. 예: [3, 1] 또는 []\
            """;
    private static final Pattern ARRAY = Pattern.compile("\\[([^\\]]*)]");
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    private static final int PREVIEW = 400;

    private final ChatModel chatModel;
    private final PolicyProperties properties;

    /**
     * @return 고른 후보의 위치(0부터) 목록. LLM 호출이나 응답 해석에 실패하면 null
     */
    List<Integer> choose(String question, List<Hit> candidates) {
        StringBuilder user = new StringBuilder("질문: ").append(question).append("\n\n");
        for (int i = 0; i < candidates.size(); i++) {
            String content = candidates.get(i).content();
            user.append('[')
                    .append(i + 1)
                    .append("] ")
                    .append(content.length() > PREVIEW ? content.substring(0, PREVIEW) : content)
                    .append("\n\n");
        }
        try {
            Prompt prompt =
                    new Prompt(
                            List.of(
                                    new SystemMessage(INSTRUCTION),
                                    new UserMessage(user.toString())),
                            ChatOptions.builder().temperature(0.0).build());
            // Spring AI 재시도가 길어지면 대화가 멈추므로 전체 시간을 제한 (FollowUpProposer.searchPolicy 와 같은 방식)
            ChatResponse response =
                    Mono.fromCallable(() -> chatModel.call(prompt))
                            .subscribeOn(Schedulers.boundedElastic())
                            .block(properties.rerankTimeout());
            if (response == null) {
                return null;
            }
            String text = response.getResult().getOutput().getText();
            Matcher array = ARRAY.matcher(text == null ? "" : text);
            if (!array.find()) {
                log.warn("정책 재순위 응답 해석 실패 answer={}", text);
                return null;
            }
            List<Integer> chosen = new ArrayList<>();
            Matcher n = NUMBER.matcher(array.group(1));
            while (n.find()) {
                int index = Integer.parseInt(n.group()) - 1;
                if (index >= 0 && index < candidates.size() && !chosen.contains(index)) {
                    chosen.add(index);
                }
            }
            return chosen;
        } catch (RuntimeException e) {
            log.warn("정책 재순위 실패, 하이브리드 결과 사용 cause={}", e.toString());
            return null;
        }
    }
}
