/**
 * 서버 API 타입 — docs/06-api-spec.md 와 1:1 (계약 파일: 두 사람 모두 리뷰)
 *
 * - 시간 필드(string)는 모두 ISO-8601 UTC. 화면에서 KST 로 변환
 * - 서버 Java 타입과 이름을 맞춤: ActionCard ↔ agent-service action/ActionCard
 * - 06 문서를 바꾸면 이 파일도 같은 PR 에서 고칩니다
 */

// ── 공통 (06 1장) ─────────────────────────────────────────

/** 에러 응답 (06 1.3). code 는 서버 ErrorCode 이름, NETWORK_ERROR 는 화면 전용 */
export interface ApiError {
  code: ErrorCode | 'NETWORK_ERROR'
  message: string
  traceId?: string
  details?: Record<string, unknown>
}

export type ErrorCode =
  | 'VALIDATION_FAILED'
  | 'IDEMPOTENCY_KEY_REQUIRED'
  | 'UNAUTHENTICATED'
  | 'LOGIN_FAILED'
  | 'FORBIDDEN'
  | 'ORDER_NOT_FOUND'
  | 'CUSTOMER_NOT_FOUND'
  | 'PRODUCT_NOT_FOUND'
  | 'ACTION_NOT_FOUND'
  | 'CONVERSATION_NOT_FOUND'
  | 'NOT_FOUND'
  | 'METHOD_NOT_ALLOWED'
  | 'INVALID_ORDER_STATE'
  | 'ORDER_BUSY'
  | 'ACTION_ALREADY_HANDLED'
  | 'ACTION_EXPIRED'
  | 'IDEMPOTENCY_IN_PROGRESS'
  | 'IDEMPOTENCY_KEY_REUSED'
  | 'DOWNSTREAM_FAILED'
  | 'LLM_UNAVAILABLE'
  | 'INTERNAL_ERROR'

/** 목록 응답 (06 1.4) */
export interface Page<T> {
  content: T[]
  page: number
  size: number
  totalElements: number
}

// ── 인증 (06 2장) ─────────────────────────────────────────

export interface LoginRequest {
  username: string
  password: string
}

export interface Operator {
  operatorId: number
  name: string
}

// ── 주문 (06 3장) ─────────────────────────────────────────

export type OrderStatus =
  'PENDING' | 'CONFIRMED' | 'STOCK_SHORT' | 'SHIPPED' | 'CANCELLED' | 'TIMEOUT'
export type OrderChannel = 'MANUAL' | 'EXTERNAL'
export type StockShortReason = 'INSUFFICIENT' | 'UNKNOWN_SKU'
export type CustomerGrade = 'PRIORITY' | 'NORMAL'

export interface CreateOrderRequest {
  customerId: number
  sku: string
  productName: string
  quantity: number
  channel: OrderChannel
}

export interface OrderAccepted {
  orderId: number
  status: OrderStatus
  createdAt: string
}

export interface Order {
  orderId: number
  customerId: number
  customerName: string
  sku: string
  productName: string
  quantity: number
  status: OrderStatus
  shortReason: StockShortReason | null
  retryCount: number
  channel: OrderChannel
  createdBy: number | null
  createdAt: string
  updatedAt: string
}

export interface OrderRetryResult {
  orderId: number
  status: OrderStatus
  retryCount: number
}

export interface OrderShipResult {
  orderId: number
  status: OrderStatus
}

export interface CancelOrderRequest {
  memo?: string
}

export interface OrderCancelResult {
  orderId: number
  status: OrderStatus
  previousStatus: OrderStatus
}

export interface Customer {
  customerId: number
  name: string
  grade: CustomerGrade
}

// ── 재고 (06 4장) ─────────────────────────────────────────

export interface Stock {
  sku: string
  productName: string
  onHand: number
  reserved: number
  available: number
  updatedAt: string
}

export interface Product {
  sku: string
  name: string
}

export interface ReceiveStockRequest {
  quantity: number
  memo?: string
}

export interface StockReceipt {
  receiptId: number
  sku: string
  quantity: number
  snapshot: { onHand: number; reserved: number; available: number }
}

/** GET /stocks/{sku}/receipts 의 항목. receivedBy 0 = 시스템(초기 재고) */
export interface StockReceiptHistory {
  receiptId: number
  sku: string
  quantity: number
  receivedBy: number
  memo: string | null
  receivedAt: string
}

// ── 알림 (06 5장) ─────────────────────────────────────────

export type NotificationLevel = 'SUCCESS' | 'INFO' | 'WARN'

/** SSE `event: notification` 의 data, GET /notifications 의 항목 */
export interface Notification {
  id: number
  level: NotificationLevel
  eventType: string
  orderId: number | null
  sku: string | null
  message: string
  createdAt: string
}

// ── 에이전트 (06 6장) ─────────────────────────────────────

export interface Conversation {
  conversationId: string
  /** 첫 질문 앞부분 (질문 전이면 null) */
  title: string | null
  createdAt: string
  /** 마지막 질문 시각. 목록은 이 순서 */
  updatedAt: string
}

export type MessageRole = 'USER' | 'ASSISTANT'

export interface ChatMessage {
  id: number
  role: MessageRole
  text: string
  action?: ActionCard | null
}

export interface SendMessageRequest {
  text: string
  /** 전송 버튼 연타 방지. 같은 값이 다시 오면 서버가 새로 처리하지 않음 */
  clientMessageId: string
}

/** POST /agent/conversations/{id}/messages 응답 SSE 이벤트 (06 6장 표) */
export type ChatStreamEvent =
  | { event: 'token'; data: { text: string } }
  | { event: 'tool'; data: { name: string; phase: 'start'; label: string } }
  | { event: 'tool'; data: { name: string; phase: 'end' } }
  | { event: 'action'; data: ActionCard }
  | { event: 'done'; data: { messageId: number } }
  | { event: 'error'; data: { code: ErrorCode; message: string } }

// 확인 카드 — 서버 agent-service action/ActionCard 와 1:1 (06 6장 "확인 카드 JSON")

export type ActionType = 'ORDER' | 'RECEIVE' | 'RETRY' | 'SHIP' | 'CANCEL'
export type ActionStatus =
  'PROPOSED' | 'EXECUTING' | 'DONE' | 'PARTIAL' | 'FAILED' | 'REJECTED' | 'EXPIRED'
export type ItemStatus = 'WAITING' | 'DONE' | 'FAILED' | 'SKIPPED'

export interface ActionItem {
  itemNo: number
  /** "OO상사 · 주문 1023 · A-100 30개" */
  displayText: string
  /** "가용 3개 → 보류될 수 있음" */
  warning: string | null
  selected: boolean
  status: ItemStatus
  /** 실행 후에만 있음 */
  resultRef?: string
  errorCode?: ErrorCode
  errorMessage?: string
}

export interface Basis {
  source: string
  section: string
}

export interface ActionCard {
  actionId: string
  actionType: ActionType
  /** 카드 제목 */
  preview: string
  status: ActionStatus
  expiresAt: string
  items: ActionItem[]
  /** RAG 근거 */
  basis: Basis[]
}

export interface ConfirmActionRequest {
  /** 생략하면 selected=true 전부 */
  selectedItemNos?: number[]
}

/** confirm, retry-failed 응답 */
export interface ActionResult {
  actionId: string
  status: ActionStatus
  items: Pick<ActionItem, 'itemNo' | 'status' | 'resultRef' | 'errorCode' | 'errorMessage'>[]
  /** 입고 후 처리할 수 있는 보류 주문이 있으면 재처리 카드 (없으면 필드 없음) */
  followUp?: FollowUp
}

/** 확인 응답의 후속 제안 (08 7.3). 채팅에 AI 메시지와 카드로 이어 붙임 */
export interface FollowUp {
  message: string
  action: ActionCard
}

export interface PolicyDocumentRequest {
  title: string
  contentMd: string
}

/** GET /agent/policies(목록: contentMd null), GET·PUT /agent/policies/{docId} */
export interface PolicyDocument {
  docId: string
  title: string
  contentMd: string | null
  chunkCount: number
  updatedAt: string
}

// ── 시뮬레이터 (06 7장) ───────────────────────────────────

export interface BurstRequest {
  count: number
  skus: string[]
  intervalMs: number
}

export interface BurstAccepted {
  burstId: string
  count: number
}

export interface BurstProgress {
  requested: number
  sent: number
  failed: number
}

// ── readModel 조회 (06 6장 /agent/views/*) ─────────────────

/** GET /agent/views/stocks 항목. productName 은 주문이 없던 품목이면 null */
export interface StockRow {
  sku: string
  productName: string | null
  onHand: number
  reserved: number
  available: number
  updatedAt: string
}

/** GET /agent/views/orders 의 content 항목 */
export interface OrderStatusRow {
  orderId: number
  customerId: number
  customerName: string
  customerGrade: CustomerGrade
  sku: string
  productName: string
  quantity: number
  status: OrderStatus
  shortReason: StockShortReason | null
  createdAt: string
  updatedAt: string
}

/** GET /agent/views/stock-short-summary 항목. available 은 재고 현황에 없는 품목이면 null */
export interface StockShortSummary {
  sku: string
  productName: string
  shortOrders: number
  shortQuantity: number
  available: number | null
}
