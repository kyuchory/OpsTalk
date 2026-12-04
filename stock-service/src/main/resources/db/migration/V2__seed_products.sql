-- 시연용 품목·재고 (docs/ddl/stock_svc.sql V2)
-- 초기 수량은 SQL로 넣지 않습니다. StockSeedRunner 가 입고 로직으로 넣어 StockReceived 를 발행합니다 (docs/09 6장).
INSERT INTO product (sku, name) VALUES
    ('A-100', '무선 바코드 스캐너'),
    ('B-200', '라벨 프린터'),
    ('C-300', '감열 라벨 롤 (1000매)'),
    ('D-400', '포장용 박스 (중)');

INSERT INTO stock (sku, on_hand, reserved) VALUES
    ('A-100', 0, 0),
    ('B-200', 0, 0),
    ('C-300', 0, 0),
    ('D-400', 0, 0);
