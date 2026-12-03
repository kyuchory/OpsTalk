/**
 * 공통 모듈.
 *
 * <ul>
 *   <li>event: EventEnvelope, EventType, Snapshot, Topics
 *   <li>outbox: OutboxEvent, OutboxAppender, OutboxRelay
 *   <li>inbox: ProcessedEvent, InboxGuard
 *   <li>idempotency: IdempotencyRecord, @Idempotent, IdempotencyAspect
 *   <li>web: ErrorResponse, ErrorCode, GlobalExceptionHandler, TraceIdFilter, OperatorContext
 *   <li>kafka: 공통 Producer/Consumer 설정, ErrorHandler
 * </ul>
 *
 * docs/01-architecture.md 4장 참고.
 */
package com.opstalk.common;
