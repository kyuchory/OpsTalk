-- =====================================================================
-- order_svc  (order-service/src/main/resources/db/migration/V1__init.sql)
-- 실행 계정: order_user  (search_path = order_svc)
-- =====================================================================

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

-- + common-tables.sql 의 outbox, processed_events, idempotency_record

-- =====================================================================
-- V2__seed.sql  (시연용 거래처)
-- =====================================================================
-- INSERT INTO customer (name, grade) VALUES
--   ('OO상사',   'PRIORITY'),
--   ('△△유통',   'NORMAL'),
--   ('□□마트',   'NORMAL'),
--   ('◇◇물산',   'PRIORITY');
