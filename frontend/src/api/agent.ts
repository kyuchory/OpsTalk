import { http } from './http'
import type {
  ActionCard,
  ActionResult,
  ActionStatus,
  ChatMessage,
  Conversation,
  Page,
} from './types'

// 에이전트 대화 (06 6장). 질문 보내기(SSE)는 sse/chatStream.ts

/** 대화 시작 → 201 */
export const startConversation = () =>
  http
    .post<Pick<Conversation, 'conversationId' | 'createdAt'>>('/agent/conversations')
    .then((r) => r.data)

/** 내 대화 목록 (최근 질문 순) */
export const listConversations = (page = 0, size = 50) =>
  http
    .get<Page<Conversation>>('/agent/conversations', { params: { page, size } })
    .then((r) => r.data)

/** 대화 기록 (새로고침 시 화면 복원) */
export const getMessages = (conversationId: string) =>
  http
    .get<ChatMessage[]>(`/agent/conversations/${encodeURIComponent(conversationId)}/messages`)
    .then((r) => r.data)

// 확인 카드 (06 6장). 쓰기 3개는 🔑 — 키 규칙은 07 7.1

/** 카드 최신 상태 */
export const getAction = (actionId: string) =>
  http.get<ActionCard>(`/agent/actions/${encodeURIComponent(actionId)}`).then((r) => r.data)

/**
 * 확인 후 실행. 키를 카드 단위로 고정(`confirm:{actionId}`) → 두 번 눌려도 한 번만 실행.
 * 결과는 "요청 접수"까지, 확정 여부는 알림 SSE 로 옴
 */
export const confirmAction = (actionId: string, selectedItemNos: number[]) =>
  http
    .post<ActionResult>(
      `/agent/actions/${encodeURIComponent(actionId)}/confirm`,
      { selectedItemNos },
      { headers: { 'Idempotency-Key': `confirm:${actionId}` } },
    )
    .then((r) => r.data)

/** 거절. 키는 `reject:{actionId}` */
export const rejectAction = (actionId: string) =>
  http
    .post<{ status: ActionStatus }>(`/agent/actions/${encodeURIComponent(actionId)}/reject`, null, {
      headers: { 'Idempotency-Key': `reject:${actionId}` },
    })
    .then((r) => r.data)

/**
 * 실패 항목만 다시 실행 → confirm 과 같은 응답.
 * 재시도는 여러 번 할 수 있으므로 키를 시도마다 새로 받음(attemptId). 같은 키면 첫 재시도 응답이 그대로 돌아옴
 */
export const retryFailedAction = (actionId: string, attemptId: string) =>
  http
    .post<ActionResult>(`/agent/actions/${encodeURIComponent(actionId)}/retry-failed`, null, {
      headers: { 'Idempotency-Key': `retry-failed:${actionId}:${attemptId}` },
    })
    .then((r) => r.data)
