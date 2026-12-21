# ADR-0011. LLM 은 OpenAI (Claude 에서 변경)

| 상태 | 날짜 | 분류 | 출처 |
|---|---|---|---|
| 채택 (처음 결정을 변경) | 2026-12-07 | AI | 00 D8·D9, 변경 이력 v0.9.4·v0.11.5 |

## 맥락

처음에는 채팅을 Claude 로 정했지만, RAG 임베딩용으로 별도 키가 하나 더 필요했습니다.

## 결정

- OpenAI 키 하나(`OPENAI_API_KEY`)로 채팅(`gpt-4.1-mini`)과 임베딩(`text-embedding-3-small`, 1536차원)을 함께 씁니다. Spring AI 사용.
- 2026-12-16: OpenAI 호환 프록시(SSAFY GMS)를 쓸 수 있게 `OPENAI_BASE_URL` 을 추가(기본은 OpenAI).

## 검토한 대안

- Claude 채팅 + 다른 공급자 임베딩: 키가 둘 (팀 결정으로 변경, 00 D8)

## 결과와 대가

- 좋은 점: 키 하나, 설정 하나
- 대가: 모델 공급자 하나에 의존. 응답 오류 시 대처는 정책 문서 '이상 상황 대응' 4장과 시연 대본 4장

## 더 볼 곳

- [`agent-service application.yml`](../../agent-service/src/main/resources/application.yml)
- [08 4장](../08-agent-ai.md)
