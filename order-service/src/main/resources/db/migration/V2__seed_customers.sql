-- 시연용 거래처 (docs/ddl/order_svc.sql V2). 등급은 재처리 우선순위 판단에 쓰임
INSERT INTO customer (name, grade) VALUES
    ('OO상사', 'PRIORITY'),
    ('△△유통', 'NORMAL'),
    ('□□마트', 'NORMAL'),
    ('◇◇물산', 'PRIORITY');
