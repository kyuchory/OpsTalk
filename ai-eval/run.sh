#!/usr/bin/env bash
# AI 평가 실행 (docs/ai-eval.md). 실제 모델을 부른다. Docker(Testcontainers) 필요.
#
#   ./ai-eval/run.sh rag                    # 정책 검색 평가, 세 방식 모두 (요청 약 250번)
#   ./ai-eval/run.sh rag HYBRID_RERANK      # 한 방식만 (쉼표로 여러 개)
#   ./ai-eval/run.sh chat [회차] [문항]      # 업무 대화 평가. 로컬 compose 필요, 회차마다 reset-demo.sh 로 로컬 데이터를 지운다
#
# 키는 infra/.env 의 OPENAI_API_KEY (GMS 를 쓰면 OPENAI_BASE_URL 도). 화면에 찍지 않는다.
set -euo pipefail
cd "$(dirname "$0")/.."

case "${1:-}" in
  rag|chat) ;;
  *) echo "사용법: $0 rag [방식] | chat [회차] [문항]"; exit 1 ;;
esac

if [ -f infra/.env ]; then
  set -a
  # shellcheck disable=SC1091
  . infra/.env
  set +a
fi
[ -n "${OPENAI_API_KEY:-}" ] || { echo "OPENAI_API_KEY 가 없다 (infra/.env)"; exit 1; }

if [ "$1" = chat ]; then
  # 운영자 비밀번호는 로컬·시연 기본값(docs/11 6장). 바꿨으면 OPSTALK_PASSWORD 로 넘긴다
  export OPSTALK_PASSWORD="${OPSTALK_PASSWORD:-opstalk1234}"
  exec python3 ai-eval/chat_eval.py --runs "${2:-3}" ${3:+--only "$3"}
fi
tests='*PolicySearchEval'

# 테스트가 찍는 요약만 보여 준다 (전체 로그는 agent-service/build/test-results/aiEval/)
modes=()
[ -n "${2:-}" ] && modes=("-PaiEvalModes=$2")
./gradlew :agent-service:aiEval --tests "$tests" ${modes[@]+"${modes[@]}"} --console=plain 2>&1 \
  | sed -n -e '/== .* 평가 ==/,/결과: /p' -e '/FAILED\|BUILD FAILED/p' \
  | sed -E 's/^ {8}//'
