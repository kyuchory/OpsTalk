-- stock_svc 초기 스키마. 원본: docs/ddl/stock_svc.sql + docs/ddl/common-tables.sql
-- 머지 후 수정 금지 (바꿀 것은 V3__... 로 추가, docs/14 7장)

-- ───────────── 재고 ─────────────
-- 품목 (시드 데이터로만 등록, 등록 API 없음)
CREATE TABLE product (
    sku        VARCHAR(50)  PRIMARY KEY,
    name       VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 재고 (품목당 1행)
CREATE TABLE stock (
    sku        VARCHAR(50) PRIMARY KEY REFERENCES product (sku),
    on_hand    INT         NOT NULL DEFAULT 0,        -- 실재고
    reserved   INT         NOT NULL DEFAULT 0,        -- 예약
    version    BIGINT      NOT NULL DEFAULT 0,        -- 변경마다 +1 → 이벤트 snapshot.stockVersion
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_stock_nonneg        CHECK (on_hand >= 0 AND reserved >= 0),
    CONSTRAINT chk_reserved_le_on_hand CHECK (reserved <= on_hand)  -- 초과 예약이 DB 수준에서 불가능
);

-- 주문별 예약 내역 (보상·출고 시 "얼마를 잡았는지" 기억)
CREATE TABLE stock_reservation (
    order_id   BIGINT      PRIMARY KEY,               -- 주문당 1행 (주문 서비스 ID, FK 없음)
    sku        VARCHAR(50) NOT NULL REFERENCES product (sku),
    quantity   INT         NOT NULL CHECK (quantity >= 0), -- 취소 선도착 방어행은 0
    status     VARCHAR(20) NOT NULL CHECK (status IN ('RESERVED', 'RELEASED', 'SHIPPED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_reservation_sku_status ON stock_reservation (sku, status);

-- 입고 이력
CREATE TABLE stock_receipt (
    receipt_id  BIGSERIAL   PRIMARY KEY,
    sku         VARCHAR(50) NOT NULL REFERENCES product (sku),
    quantity    INT         NOT NULL CHECK (quantity > 0),
    received_by BIGINT      NOT NULL,                 -- 등록 운영자
    memo        VARCHAR(200),
    received_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_receipt_sku ON stock_receipt (sku, received_at DESC);

-- ───────────── 공통 (outbox, processed_events, idempotency_record) ─────────────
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
