import { http } from './http'
import type { PolicyDocument, PolicyDocumentRequest } from './types'

// 정책 문서 관리 (06 6장). 저장하면 서버가 조각을 지우고 다시 적재(임베딩)함

const path = (docId: string) => `/agent/policies/${encodeURIComponent(docId)}`

/** 목록 (docId 순, contentMd 는 null) */
export const listPolicies = () => http.get<PolicyDocument[]>('/agent/policies').then((r) => r.data)

/** 문서 하나 (본문 포함) */
export const getPolicy = (docId: string) =>
  http.get<PolicyDocument>(path(docId)).then((r) => r.data)

/** 등록·수정 → 재적재. idempotencyKey 는 저장 버튼 한 번에 하나 */
export const savePolicy = (docId: string, request: PolicyDocumentRequest, idempotencyKey: string) =>
  http
    .put<PolicyDocument>(path(docId), request, { headers: { 'Idempotency-Key': idempotencyKey } })
    .then((r) => r.data)

/** 문서와 조각 삭제. 없는 문서여도 성공 */
export const deletePolicy = (docId: string) => http.delete<void>(path(docId)).then(() => undefined)
