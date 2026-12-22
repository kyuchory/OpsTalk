#!/usr/bin/env bash
# AI 평가 실행 (docs/ai-eval.md). 실제 모델을 부른다. Docker(Testcontainers) 필요.
#
#   ./ai-eval/run.sh rag      # 정책 검색 평가 (임베딩 약 100번)
#
# 키는 infra/.env 의 OPENAI_API_KEY (GMS 를 쓰면 OPENAI_BASE_URL 도). 화면에 찍지 않는다.
set -euo pipefail
cd "$(dirname "$0")/.."

case "${1:-}" in
  rag) tests='*PolicySearchEval' ;;
  *) echo "사용법: $0 rag"; exit 1 ;;
esac

if [ -f infra/.env ]; then
  set -a
  # shellcheck disable=SC1091
  . infra/.env
  set +a
fi
[ -n "${OPENAI_API_KEY:-}" ] || { echo "OPENAI_API_KEY 가 없다 (infra/.env)"; exit 1; }

# 테스트가 찍는 요약만 보여 준다 (전체 로그는 agent-service/build/test-results/aiEval/)
./gradlew :agent-service:aiEval --tests "$tests" --console=plain 2>&1 \
  | sed -n -e '/== .* 평가 ==/,/결과: /p' -e '/FAILED\|BUILD FAILED/p' \
  | sed -E 's/^ {8}//'
