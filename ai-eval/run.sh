#!/usr/bin/env bash
# AI 평가 실행 (docs/ai-eval.md). 실제 모델을 부른다. Docker(Testcontainers) 필요.
#
#   ./ai-eval/run.sh rag                    # 정책 검색 평가, 세 방식 모두 (요청 약 250번)
#   ./ai-eval/run.sh rag HYBRID_RERANK      # 한 방식만 (쉼표로 여러 개)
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
modes=()
[ -n "${2:-}" ] && modes=("-PaiEvalModes=$2")
./gradlew :agent-service:aiEval --tests "$tests" ${modes[@]+"${modes[@]}"} --console=plain 2>&1 \
  | sed -n -e '/== .* 평가 ==/,/결과: /p' -e '/FAILED\|BUILD FAILED/p' \
  | sed -E 's/^ {8}//'
