-- =====================================================================
-- stock_svc  (stock-service/src/main/resources/db/migration/V1__init.sql)
-- 실행 계정: stock_user  (search_path = stock_svc)
-- =====================================================================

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

-- + common-tables.sql 의 outbox, processed_events, idempotency_record

-- =====================================================================
-- V2__seed.sql  (시연용 품목·재고)
-- =====================================================================
-- INSERT INTO product (sku, name) VALUES
--   ('A-100', '무선 바코드 스캐너'),
--   ('B-200', '라벨 프린터'),
--   ('C-300', '감열 라벨 롤 (1000매)'),
--   ('D-400', '포장용 박스 (중)');
-- INSERT INTO stock (sku, on_hand, reserved) VALUES
--   ('A-100', 0, 0), ('B-200', 0, 0), ('C-300', 0, 0), ('D-400', 0, 0);
-- 초기 수량은 SQL로 넣지 않음 → dev 프로필 시드 러너가 입고 로직으로 넣어 StockReceived 발행
--   (A-100: 20, B-200: 5, C-300: 300, D-400: 0)  ※ 09-readmodel.md 6장
