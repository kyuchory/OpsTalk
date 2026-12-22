# AI 평가

> 정책 검색(RAG)과 에이전트 대화를 실제 모델로 재는 평가 세트와 실행기이다. 결과와 해석은 [docs/ai-eval.md](../docs/ai-eval.md)에 있다.

| 파일 | 내용 |
|---|---|
| `rag-questions.yml` | RAG 검색 세트 48문항 (정답 섹션) |
| `chat-scenarios.yml` | 업무 대화 세트 36문항 (기대 도구·카드·채점 기준) |
| `chat_eval.py` | 업무 대화 실행기. 로컬 compose 에 대화를 보내고 도구·카드는 기계로, 내용은 LLM 심판으로 채점 |
| `run.sh` | `./ai-eval/run.sh rag [방식]` — `infra/.env` 의 키로 `:agent-service:aiEval` 실행. 방식은 `VECTOR`·`HYBRID`·`HYBRID_RERANK` (생략하면 모두). `./ai-eval/run.sh chat [회차] [문항]` — 업무 대화 평가 |
| `results/` | 실행마다 남는 결과 JSON |

- Docker 가 떠 있어야 한다 (rag: Testcontainers pgvector, chat: 로컬 compose 전체)
- **chat 은 회차마다 `reset-demo.sh` 로 로컬 주문·재고·대화를 지운다.** PyYAML 필요
- 실제 모델을 부른다. 1회 요청 수는 docs/ai-eval.md 2장
- 평소 `./gradlew build` 와 CI 에서는 실행되지 않는다 (`ai-eval` 태그)
