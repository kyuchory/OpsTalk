package com.opstalk.agent.tools;

import com.opstalk.agent.config.PolicyProperties;
import com.opstalk.agent.rag.PolicyIngestor;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.document.Document;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Component;

/** 정책 문서 검색 도구 (docs/08 9.3) */
@Component
@RequiredArgsConstructor
public class PolicyTools implements AgentTools {

    private final VectorStore vectorStore;
    private final PolicyProperties properties;

    /**
     * 검색된 정책 조각. title·section 은 답변 출처이자 확인 카드 basis(source, section) 값.
     *
     * @param score 질문과 비슷한 정도 (0~1, 클수록 비슷)
     */
    public record PolicyHit(
            String docId, String title, String section, String content, double score) {}

    @Tool(
            name = "search_policy",
            description =
                    """
                    업무 정책, 처리 기준, 우선순위, 규칙, 용어 설명, 이상 상황 대응 절차 문서를 검색한다.
                    결과의 title 과 section 을 답변에 출처로 붙인다.
                    재고 수량이나 주문 상태 같은 현재 값은 여기에 없다 (그건 다른 조회 도구 사용).\
                    """)
    public Object searchPolicy(
            @ToolParam(description = "찾을 내용을 담은 질문, 예: 재고 부족 주문 재처리 우선순위") String question,
            ToolContext ctx) {
        return ToolCalls.run(
                ctx,
                "search_policy",
                "정책 문서 검색 중",
                () -> {
                    if (ToolCalls.isBlank(question)) {
                        return ToolResults.NotFound.of("검색할 질문이 비어 있습니다.");
                    }
                    List<PolicyHit> hits = search(question.strip());
                    return hits.isEmpty()
                            ? ToolResults.NotFound.of("관련 정책 문서를 찾지 못했습니다. 근거 없이 규칙을 지어내지 말 것.")
                            : hits;
                });
    }

    List<PolicyHit> search(String question) {
        List<Document> found =
                vectorStore.similaritySearch(
                        SearchRequest.builder()
                                .query(question)
                                .topK(properties.topK())
                                .similarityThreshold(properties.similarityThreshold())
                                .build());
        return found == null
                ? List.of()
                : found.stream()
                        .map(
                                d ->
                                        new PolicyHit(
                                                String.valueOf(
                                                        d.getMetadata().get(PolicyIngestor.DOC_ID)),
                                                String.valueOf(
                                                        d.getMetadata().get(PolicyIngestor.TITLE)),
                                                String.valueOf(
                                                        d.getMetadata()
                                                                .get(PolicyIngestor.SECTION)),
                                                d.getText(),
                                                d.getScore() == null
                                                        ? 0
                                                        : Math.round(d.getScore() * 1000) / 1000.0))
                        .toList();
    }
}
