-- =====================================================================
-- readmodel  (readmodel-projector/.../db/migration/V1__init.sql)
-- 실행 계정: projector_user  (agent_user는 SELECT만 가능 — 00-init 의 DEFAULT PRIVILEGES)
-- =====================================================================

-- 품목별 재고 현황 (stock-events 의 snapshot 으로 덮어씀)
CREATE TABLE stock_snapshot (
    sku           VARCHAR(50)  PRIMARY KEY,
    product_name  VARCHAR(100),                       -- 주문 이벤트의 productName 으로 채움
    on_hand       INT          NOT NULL,
    reserved      INT          NOT NULL,
    available     INT          NOT NULL,
    stock_version BIGINT       NOT NULL,              -- 이보다 큰 버전의 이벤트만 반영
    updated_at    TIMESTAMPTZ  NOT NULL
);
CREATE INDEX idx_rm_stock_available ON stock_snapshot (available);

-- 주문별 현황 (order-events 로 갱신)
CREATE TABLE order_status (
    order_id       BIGINT       PRIMARY KEY,
    customer_id    BIGINT       NOT NULL,
    customer_name  VARCHAR(100) NOT NULL,
    customer_grade VARCHAR(20)  NOT NULL,
    sku            VARCHAR(50)  NOT NULL,
    product_name   VARCHAR(100) NOT NULL,
    quantity       INT          NOT NULL,
    status         VARCHAR(20)  NOT NULL,
    short_reason   VARCHAR(30),
    created_at     TIMESTAMPTZ  NOT NULL,             -- 주문 접수 시각 (재처리 순서 기준)
    updated_at     TIMESTAMPTZ  NOT NULL              -- 마지막 반영 이벤트의 occurredAt
);
CREATE INDEX idx_rm_order_status_sku ON order_status (status, sku, created_at);
CREATE INDEX idx_rm_order_customer   ON order_status (customer_name, created_at DESC);

-- 프로젝터의 중복 처리 방지
CREATE TABLE processed_events (
    event_id     UUID        PRIMARY KEY,
    event_type   VARCHAR(50) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
