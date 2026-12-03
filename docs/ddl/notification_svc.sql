-- =====================================================================
-- notification_svc  (notification-service/.../db/migration/V1__init.sql)
-- 실행 계정: notification_user
-- =====================================================================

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

-- + common-tables.sql 의 processed_events
-- (notification.event_id UNIQUE 가 이미 중복을 막지만, 알림을 만들지 않는 이벤트도 기록하기 위해 둠)
