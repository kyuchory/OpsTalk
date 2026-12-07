-- order_svc 초기 스키마. 원본: docs/ddl/order_svc.sql + docs/ddl/common-tables.sql
-- 머지 후 수정 금지 (바꿀 것은 V3__... 로 추가, docs/14 7장)

-- ───────────── 주문 ─────────────
-- 거래처
CREATE TABLE customer (
    customer_id BIGSERIAL    PRIMARY KEY,
    name        VARCHAR(100) NOT NULL UNIQUE,         -- AI가 이름으로 찾음 ("OO상사")
    grade       VARCHAR(20)  NOT NULL DEFAULT 'NORMAL'
                CHECK (grade IN ('PRIORITY', 'NORMAL')), -- 재처리 우선순위 판단에 사용 (정책 문서와 연결)
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 주문 (1주문 = 1품목)
CREATE TABLE orders (
    order_id           BIGSERIAL    PRIMARY KEY,
    customer_id        BIGINT       NOT NULL REFERENCES customer (customer_id),
    customer_name      VARCHAR(100) NOT NULL,          -- 주문 당시 거래처명 스냅샷
    sku                VARCHAR(50)  NOT NULL,          -- 재고 서비스 품목 코드 (다른 스키마라 FK 없음)
    product_name       VARCHAR(100) NOT NULL,          -- 주문 당시 품명 스냅샷
    quantity           INT          NOT NULL CHECK (quantity > 0),
    status             VARCHAR(20)  NOT NULL
                       CHECK (status IN ('PENDING', 'CONFIRMED', 'STOCK_SHORT',
                                         'SHIPPED', 'CANCELLED', 'TIMEOUT')),
    short_reason       VARCHAR(30),                    -- STOCK_SHORT 사유: INSUFFICIENT / UNKNOWN_SKU
    retry_count        INT          NOT NULL DEFAULT 0,-- 재처리 횟수
    channel            VARCHAR(20)  NOT NULL CHECK (channel IN ('MANUAL', 'EXTERNAL')),
    created_by         BIGINT,                         -- 등록 운영자 (EXTERNAL이면 NULL)
    pending_since      TIMESTAMPTZ  NOT NULL DEFAULT now(), -- 마지막으로 PENDING이 된 시각 (타임아웃 기준)
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);
-- 상태별 목록·타임아웃 스캔
CREATE INDEX idx_orders_status_pending ON orders (status, pending_since);
-- 품목별 보류 주문 조회 (재처리 대상 찾기)
CREATE INDEX idx_orders_sku_status     ON orders (sku, status);
CREATE INDEX idx_orders_customer       ON orders (customer_id, created_at DESC);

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
