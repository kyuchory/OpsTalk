-- notification_svc 초기 스키마. 원본: docs/ddl/notification_svc.sql + common-tables.sql(processed_events)
-- 실행 계정 notification_user
-- 머지 후 수정 금지 (docs/14 7장)

CREATE TABLE notification (
    id          BIGSERIAL    PRIMARY KEY,             -- SSE 이벤트 id로 사용 (Last-Event-ID 재전송 기준)
    event_id    UUID         NOT NULL UNIQUE,         -- 원본 Kafka 이벤트 (같은 이벤트로 알림 2개 생성 방지)
    event_type  VARCHAR(50)  NOT NULL,
    level       VARCHAR(10)  NOT NULL CHECK (level IN ('INFO', 'SUCCESS', 'WARN')),
    order_id    BIGINT,                               -- 주문 관련 알림이면 주문 ID
    sku         VARCHAR(50),
    message     TEXT         NOT NULL,                -- "OO상사 주문 1023 (A-100 30개) 확정"
    trace_id    VARCHAR(64),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_notification_created ON notification (created_at DESC);

-- 이미 처리한 이벤트 (알림을 만들지 않는 이벤트도 기록)
CREATE TABLE processed_events (
    event_id     UUID        PRIMARY KEY,
    event_type   VARCHAR(50) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
