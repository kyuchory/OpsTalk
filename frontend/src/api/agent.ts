import { http } from './http'
import type { ChatMessage, Conversation, Page } from './types'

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
