package com.opstalk.agent;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** 테스트용 PostgreSQL (compose 와 같은 pgvector:pg16, vector 확장 + readmodel 조회 테이블) */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresTestContainer {

    @Bean
    @ServiceConnection
    PostgreSQLContainer<?> postgres() {
        return new PostgreSQLContainer<>(
                        DockerImageName.parse("pgvector/pgvector:pg16")
                                .asCompatibleSubstituteFor("postgres"))
                .withInitScript("init-test-db.sql");
    }
}
