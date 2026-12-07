-- agent_svc 초기 스키마. 원본: docs/ddl/agent_svc.sql + docs/ddl/common-tables.sql 의 idempotency_record
-- 머지 후 수정 금지 (바꿀 것은 V2__... 로 추가, docs/14 7장)
-- vector 타입은 public 스키마의 확장(infra/postgres/init)에 있음. agent_user 의 search_path = agent_svc, public

-- 대화
CREATE TABLE conversation (
    conversation_id UUID        PRIMARY KEY,
    operator_id     BIGINT      NOT NULL,
    title           VARCHAR(100),                    -- 첫 질문 앞부분 (목록 표시용)
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_conversation_operator ON conversation (operator_id, updated_at DESC);

-- 대화 메시지 (LLM에 다시 보낼 기록)
CREATE TABLE message (
    id              BIGSERIAL   PRIMARY KEY,
    conversation_id UUID        NOT NULL REFERENCES conversation (conversation_id),
    role            VARCHAR(20) NOT NULL CHECK (role IN ('USER', 'ASSISTANT', 'TOOL', 'SYSTEM_EVENT')),
    content         JSONB       NOT NULL,             -- 텍스트, tool_use, tool_result, 확인카드 참조
    client_message_id VARCHAR(64) UNIQUE,             -- 화면이 보낸 메시지 ID (USER만, 전송 연타 방지)
    action_id       UUID,                             -- 이 메시지에서 만든 확인 카드 (ASSISTANT만)
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_message_conversation ON message (conversation_id, id);

-- 확인 대기 작업 (AI 제안 1건)
CREATE TABLE pending_action (
    action_id       UUID        PRIMARY KEY,
    conversation_id UUID        NOT NULL REFERENCES conversation (conversation_id),
    operator_id     BIGINT      NOT NULL,             -- 제안받은 운영자 (본인만 확인 가능)
    action_type     VARCHAR(20) NOT NULL
                    CHECK (action_type IN ('ORDER', 'RECEIVE', 'RETRY', 'SHIP', 'CANCEL')),
    preview         TEXT        NOT NULL,             -- 카드 제목 문구 (무엇을 승인했는지 기록)
    status          VARCHAR(20) NOT NULL
                    CHECK (status IN ('PROPOSED', 'EXECUTING', 'DONE', 'PARTIAL',
                                      'FAILED', 'REJECTED', 'EXPIRED')),
    version         INT         NOT NULL DEFAULT 0,   -- JPA @Version (낙관적 락: 더블클릭·동시 확인 방지)
    expires_at      TIMESTAMPTZ NOT NULL,             -- 제안 후 5분
    confirmed_by    BIGINT,
    confirmed_at    TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_action_status_expires ON pending_action (status, expires_at);

-- 확인 대기 작업의 항목 (작업 1 : 항목 N)
CREATE TABLE pending_action_item (
    action_id     UUID         NOT NULL REFERENCES pending_action (action_id),
    item_no       INT          NOT NULL,              -- 카드 표시 순서 1, 2, ...
    params        JSONB        NOT NULL,              -- {"orderId":1023} / {"customerId":1,"sku":"A-100","qty":30} ...
    display_text  VARCHAR(200) NOT NULL,              -- 카드의 한 줄 "OO상사 · A-100 · 30개"
    warning       VARCHAR(200),                       -- "현재 가용 3개 → 보류될 수 있음"
    selected      BOOLEAN      NOT NULL DEFAULT true, -- 운영자가 체크 해제하면 false
    status        VARCHAR(20)  NOT NULL DEFAULT 'WAITING'
                  CHECK (status IN ('WAITING', 'DONE', 'FAILED', 'SKIPPED')),
    result_ref    VARCHAR(50),                        -- 생성된 주문 ID, 입고 ID 등
    error_code    VARCHAR(50),                        -- 서비스가 돌려준 에러 코드
    error_message TEXT,
    PRIMARY KEY (action_id, item_no)
);

-- 정책 문서 조각 (Spring AI PgVectorStore 기본 테이블 구조)
-- application.yml: spring.ai.vectorstore.pgvector.initialize-schema=false
CREATE TABLE vector_store (
    id        UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    content   TEXT NOT NULL,                          -- 조각 원문
    metadata  JSON,                                   -- {"title":"재고 부족 처리 기준","docId":"policy-01","section":"3"}
    embedding vector(1536)                            -- OpenAI text-embedding-3-small
);
CREATE INDEX idx_vector_store_embedding
    ON vector_store USING hnsw (embedding vector_cosine_ops);  -- 코사인 유사도 근사 검색

-- 정책 문서 원본 목록 (재적재·삭제 관리용)
CREATE TABLE policy_document (
    doc_id      VARCHAR(50)  PRIMARY KEY,             -- policy-01
    title       VARCHAR(200) NOT NULL,
    content_md  TEXT         NOT NULL,                -- 원문 마크다운
    chunk_count INT          NOT NULL DEFAULT 0,
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);


-- ───────────── 공통 (확인 API 재요청 대비, 22 에서 사용) ─────────────
CREATE TABLE idempotency_record (
    idempotency_key VARCHAR(100) PRIMARY KEY,         -- 요청 헤더 Idempotency-Key
    request_method  VARCHAR(10)  NOT NULL,            -- POST
    request_path    VARCHAR(200) NOT NULL,            -- /orders/1023/ship
    request_hash    CHAR(64)     NOT NULL,            -- 요청 본문 SHA-256 (같은 키에 다른 요청 감지)
    response_status INT          NOT NULL,            -- 처음 응답한 HTTP 상태 (0 = 같은 트랜잭션에서 처리 중인 자리표시, 07 문서 7.2)
    response_body   JSONB,                            -- 처음 응답한 본문 (재요청 시 그대로 반환)
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_idem_created ON idempotency_record (created_at);
