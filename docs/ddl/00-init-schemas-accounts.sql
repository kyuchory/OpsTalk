-- =====================================================================
-- 00-init-schemas-accounts.sql
-- 실행 주체: PostgreSQL 슈퍼유저 (docker-compose의 postgres 초기화 스크립트)
-- 위치: infra/postgres/init/00-init.sql 로 복사해서 사용
-- 역할: 서비스별 계정·스키마 생성, 권한 분리, pgvector 확장 설치
-- 테이블은 만들지 않음 → 각 서비스가 Flyway로 자기 스키마에 생성
-- =====================================================================

-- 1) pgvector 확장 (슈퍼유저만 설치 가능)
CREATE EXTENSION IF NOT EXISTS vector;

-- 2) 서비스별 계정 (비밀번호는 .env 값과 맞출 것. 여기 값은 로컬 개발용)
CREATE USER order_user        PASSWORD 'order_pw';
CREATE USER stock_user        PASSWORD 'stock_pw';
CREATE USER notification_user PASSWORD 'notification_pw';
CREATE USER agent_user        PASSWORD 'agent_pw';
CREATE USER projector_user    PASSWORD 'projector_pw';

-- 3) 스키마를 만들면서 소유자를 해당 계정으로 지정
--    → 그 계정은 자기 스키마 안에서 테이블 생성·변경 가능 (Flyway 실행 가능)
CREATE SCHEMA order_svc        AUTHORIZATION order_user;
CREATE SCHEMA stock_svc        AUTHORIZATION stock_user;
CREATE SCHEMA notification_svc AUTHORIZATION notification_user;
CREATE SCHEMA agent_svc        AUTHORIZATION agent_user;
CREATE SCHEMA readmodel        AUTHORIZATION projector_user;

-- 4) public 스키마는 아무도 쓰지 못하게 (실수로 public에 테이블 생성 방지)
REVOKE ALL ON SCHEMA public FROM PUBLIC;

-- 5) 각 계정의 기본 search_path를 자기 스키마로
ALTER USER order_user        SET search_path = order_svc;
ALTER USER stock_user        SET search_path = stock_svc;
ALTER USER notification_user SET search_path = notification_svc;
ALTER USER agent_user        SET search_path = agent_svc, public;  -- vector 타입은 public에 설치됨
ALTER USER projector_user    SET search_path = readmodel;

-- 6) vector 타입·함수 사용 권한 (확장이 public 스키마에 설치되므로 USAGE만 허용)
GRANT USAGE ON SCHEMA public TO agent_user;

-- 7) 에이전트는 readmodel을 읽기만 가능
GRANT USAGE ON SCHEMA readmodel TO agent_user;
--    프로젝터(projector_user)가 앞으로 만드는 테이블에 자동으로 SELECT 권한 부여
ALTER DEFAULT PRIVILEGES FOR ROLE projector_user IN SCHEMA readmodel
    GRANT SELECT ON TABLES TO agent_user;

-- 확인용 (다른 서비스 스키마 접근 시 permission denied 가 나와야 정상)
-- SET ROLE order_user;  SELECT * FROM stock_svc.stock;  -- ERROR: permission denied
