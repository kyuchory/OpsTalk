-- 확인 카드의 정책 근거 (docs/06 6장 확인 카드 JSON 의 basis). 카드를 다시 조회할 때도 같은 근거를 보여 주기 위해 저장 (22a)
-- 원본: docs/ddl/agent_svc.sql
ALTER TABLE pending_action ADD COLUMN basis JSONB NOT NULL DEFAULT '[]';
