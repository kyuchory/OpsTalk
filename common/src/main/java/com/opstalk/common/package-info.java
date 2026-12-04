/**
 * 공통 모듈.
 *
 * <ul>
 *   <li>event: EventEnvelope, EventType, Snapshot, Topics
 *   <li>outbox: OutboxEvent, OutboxAppender, OutboxRelay
 *   <li>inbox: ProcessedEvent, InboxGuard
 *   <li>idempotency: IdempotencyExecutor, IdempotencyCleaner (opstalk.idempotency.enabled=true 인
 *       서비스만)
 *   <li>trace: TraceContext (traceId 를 로그 MDC 에 열고 닫음. HTTP·Kafka 공통)
 *   <li>web: ErrorResponse, ErrorCode, BusinessException, GlobalExceptionHandler, TraceIdFilter,
 *       OperatorContext
 *   <li>kafka: 공통 Producer/Consumer 설정, ErrorHandler
 * </ul>
 *
 * docs/01-architecture.md 4장 참고.
 */
package com.opstalk.common;
