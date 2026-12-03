/**
 * 공통 모듈.
 * <ul>
 *   <li>event: EventEnvelope, EventType, Snapshot, Topics</li>
 *   <li>outbox: OutboxEvent, OutboxAppender, OutboxRelay</li>
 *   <li>inbox: ProcessedEvent, InboxGuard</li>
 *   <li>idempotency: IdempotencyRecord, @Idempotent, IdempotencyAspect</li>
 *   <li>web: ErrorResponse, ErrorCode, GlobalExceptionHandler, TraceIdFilter, OperatorContext</li>
 *   <li>kafka: 공통 Producer/Consumer 설정, ErrorHandler</li>
 * </ul>
 * docs/01-architecture.md 4장 참고.
 */
package com.opstalk.common;
