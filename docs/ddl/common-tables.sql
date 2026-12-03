-- =====================================================================
-- common-tables.sql
-- 이벤트를 발행·구독하거나 쓰기 API를 가진 서비스가 자기 스키마에 똑같이 두는 테이블
-- 각 서비스의 V1__init.sql 맨 아래에 이 내용을 포함해 둠 (서비스마다 필요한 것만)
--   outbox            : 주문, 재고
--   processed_events  : 주문, 재고, 알림, 프로젝터
--   idempotency_record: 주문, 재고, 에이전트
-- =====================================================================

-- 보낼 이벤트 (업무 데이터와 같은 트랜잭션에서 INSERT)
CREATE TABLE outbox (
    id            BIGSERIAL    PRIMARY KEY,           -- 발행 순서 = id 순서
    event_id      UUID         NOT NULL UNIQUE,       -- 봉투의 eventId (수신 측 중복 제거 기준)
    event_type    VARCHAR(50)  NOT NULL,              -- OrderCreated 등
    topic         VARCHAR(50)  NOT NULL,              -- order-events / stock-events
    message_key   VARCHAR(50)  NOT NULL,              -- Kafka 파티션 키 (orderId 또는 sku)
    payload       JSONB        NOT NULL,              -- 봉투 전체 JSON
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at  TIMESTAMPTZ,                        -- NULL = 아직 발행 안 됨
    attempt_count INT          NOT NULL DEFAULT 0,    -- 발행 시도 횟수 (모니터링용)
    last_error    TEXT                                -- 마지막 발행 실패 사유
);
-- 미발행 행만 빠르게 찾기 위한 부분 인덱스
CREATE INDEX idx_outbox_unpublished ON outbox (id) WHERE published_at IS NULL;

-- 이미 처리한 이벤트 (수신 측 멱등성)
CREATE TABLE processed_events (
    event_id     UUID        PRIMARY KEY,             -- 같은 eventId 두 번째 INSERT는 PK 충돌
    event_type   VARCHAR(50) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 쓰기 API 멱등성 기록
CREATE TABLE idempotency_record (
    idempotency_key VARCHAR(100) PRIMARY KEY,         -- 요청 헤더 Idempotency-Key
    request_method  VARCHAR(10)  NOT NULL,            -- POST
    request_path    VARCHAR(200) NOT NULL,            -- /orders/1023/ship
    request_hash    CHAR(64)     NOT NULL,            -- 요청 본문 SHA-256 (같은 키에 다른 요청 감지)
    response_status INT          NOT NULL,            -- 처음 응답한 HTTP 상태 (0 = 같은 트랜잭션에서 처리 중인 자리표시, 07 문서 7.2)
    response_body   JSONB,                            -- 처음 응답한 본문 (재요청 시 그대로 반환)
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
-- 오래된 기록 정리용 (스케줄러가 24시간 지난 행 삭제)
CREATE INDEX idx_idem_created ON idempotency_record (created_at);
