-- 실제 환경은 infra/postgres/init 이 확장을 설치함. 테스트 컨테이너에도 같은 확장
CREATE EXTENSION IF NOT EXISTS vector;

-- readModel 조회 테이블 (실제로는 readmodel-projector 의 Flyway 가 만듦. docs/ddl/readmodel.sql 과 같게 유지)
CREATE SCHEMA readmodel;

CREATE TABLE readmodel.stock_snapshot (
    sku           VARCHAR(50)  PRIMARY KEY,
    product_name  VARCHAR(100),
    on_hand       INT          NOT NULL,
    reserved      INT          NOT NULL,
    available     INT          NOT NULL,
    stock_version BIGINT       NOT NULL,
    updated_at    TIMESTAMPTZ  NOT NULL
);

CREATE TABLE readmodel.order_status (
    order_id       BIGINT       PRIMARY KEY,
    customer_id    BIGINT       NOT NULL,
    customer_name  VARCHAR(100) NOT NULL,
    customer_grade VARCHAR(20)  NOT NULL,
    sku            VARCHAR(50)  NOT NULL,
    product_name   VARCHAR(100) NOT NULL,
    quantity       INT          NOT NULL,
    status         VARCHAR(20)  NOT NULL,
    short_reason   VARCHAR(30),
    created_at     TIMESTAMPTZ  NOT NULL,
    updated_at     TIMESTAMPTZ  NOT NULL
);
