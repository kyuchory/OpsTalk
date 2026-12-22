package com.opstalk.agent.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 하이브리드 검색의 글자 일치 점수 (docs/ai-eval.md 4장) */
class KeywordScorerTest {

    static final List<String> DOCS =
            List.of(
                    "출고·취소 규칙 > 3. 취소 가능 상태\n출고 완료 주문은 취소할 수 없다. 이미 나간 물건은 반품 절차로 처리한다.",
                    "출고·취소 규칙 > 5. 취소 메모\n취소할 때는 이유를 메모로 남긴다. 메모는 200자까지.",
                    "재고 부족 처리 기준 > 1. 보류\n가용 부족(INSUFFICIENT): 품목은 있지만 가용재고가 주문 수량보다 적다.");

    @Test
    void 한글은_글자_2개씩_영문은_낱말로_자른다() {
        assertThat(KeywordScorer.terms("반품은 INSUFFICIENT 해?"))
                .containsExactly("반품", "품은", "insufficient", "해");
    }

    @Test
    void 조사가_붙어도_같은_낱말이_있는_조각이_1위다() {
        List<KeywordScorer.Score> scores = KeywordScorer.score("반품은 어떻게 해?", DOCS);

        assertThat(scores.get(0).bm25()).isGreaterThan(scores.get(1).bm25()).isGreaterThan(0);
        assertThat(scores.get(2).bm25()).isZero();
    }

    @Test
    void 영문_코드는_대소문자_없이_맞춘다() {
        List<KeywordScorer.Score> scores = KeywordScorer.score("insufficient 사유", DOCS);

        assertThat(scores.get(2).bm25()).isGreaterThan(0);
        assertThat(scores.get(2).coverage()).isGreaterThan(scores.get(0).coverage());
    }

    @Test
    void 문서에_없는_낱말뿐인_질문은_비율이_0이다() {
        assertThat(KeywordScorer.score("환율 알려줘", DOCS))
                .allMatch(s -> s.coverage() == 0 && s.bm25() == 0);
    }
}
