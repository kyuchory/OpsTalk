package com.opstalk.stock.infra;

import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 현재 트랜잭션의 잠금 대기 한도 (docs/07 3장: 3초).
 *
 * <p>PostgreSQL 은 {@code FOR UPDATE} 문장 단위 대기 시간을 지원하지 않아(Hibernate 의 lock.timeout 힌트가 무시됨) {@code
 * SET LOCAL lock_timeout} 으로 트랜잭션 단위로 겁니다. 넘으면 예외 → 리스너는 재시도합니다.
 */
@Component
@RequiredArgsConstructor
public class LockTimeouts {

    public static final Duration SAGA = Duration.ofSeconds(3);

    private final JdbcTemplate jdbc;

    /** 반드시 트랜잭션 안에서 호출. 트랜잭션이 끝나면 원래 값으로 돌아감 */
    public void limit(Duration timeout) {
        jdbc.execute("SET LOCAL lock_timeout = " + timeout.toMillis());
    }
}
