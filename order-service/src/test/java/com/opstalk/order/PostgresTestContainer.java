package com.opstalk.order;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 테스트용 PostgreSQL (compose 와 같은 pgvector:pg16). {@code @Import(PostgresTestContainer.class)} 로 씁니다.
 *
 * <p>빈으로 등록하므로 같은 설정을 쓰는 테스트들은 컨텍스트와 컨테이너를 함께 재사용합니다. 재고 서비스와 같은 방식이지만, 다른 서비스 모듈은 import 하지
 * 않으므로(docs/14 1.1) 따로 둡니다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresTestContainer {

    @Bean
    @ServiceConnection
    PostgreSQLContainer<?> postgres() {
        return new PostgreSQLContainer<>(
                DockerImageName.parse("pgvector/pgvector:pg16")
                        .asCompatibleSubstituteFor("postgres"));
    }
}
