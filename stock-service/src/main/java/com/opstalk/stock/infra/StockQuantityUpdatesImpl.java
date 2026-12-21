package com.opstalk.stock.infra;

import com.opstalk.stock.domain.StockNumbers;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/**
 * {@link StockQuantityUpdates} 구현. Spring Data 가 이름 규칙({@code Impl})으로 {@link StockRepository} 에
 * 붙입니다.
 *
 * <p>JPA {@code @Modifying} + {@code RETURNING} 조합은 Hibernate 버전에 따라 동작이 달라 JdbcTemplate 으로 실행합니다
 * (docs/07 4장 주석). JpaTransactionManager 가 같은 커넥션을 쓰게 하므로 서비스 트랜잭션에 그대로 참여합니다.
 */
@RequiredArgsConstructor
class StockQuantityUpdatesImpl implements StockQuantityUpdates {

    private static final String RETURNING = " RETURNING on_hand, reserved, version";

    private static final RowMapper<StockNumbers> NUMBERS =
            (rs, i) ->
                    new StockNumbers(
                            rs.getInt("on_hand"), rs.getInt("reserved"), rs.getLong("version"));

    private final JdbcTemplate jdbc;

    @Override
    public Optional<StockNumbers> reserveIfAvailable(String sku, int quantity) {
        return update(
                """
                UPDATE stock
                   SET reserved = reserved + ?, version = version + 1, updated_at = now()
                 WHERE sku = ?
                   AND on_hand - reserved >= ?
                """,
                quantity,
                sku,
                quantity);
    }

    @Override
    public Optional<StockNumbers> release(String sku, int quantity) {
        return update(
                """
                UPDATE stock
                   SET reserved = reserved - ?, version = version + 1, updated_at = now()
                 WHERE sku = ?
                """,
                quantity,
                sku);
    }

    @Override
    public Optional<StockNumbers> ship(String sku, int quantity) {
        return update(
                """
                UPDATE stock
                   SET on_hand = on_hand - ?, reserved = reserved - ?,
                       version = version + 1, updated_at = now()
                 WHERE sku = ?
                """,
                quantity,
                quantity,
                sku);
    }

    @Override
    public Optional<StockNumbers> receive(String sku, int quantity) {
        return update(
                """
                UPDATE stock
                   SET on_hand = on_hand + ?, version = version + 1, updated_at = now()
                 WHERE sku = ?
                """,
                quantity,
                sku);
    }

    private Optional<StockNumbers> update(String sql, Object... args) {
        List<StockNumbers> rows = jdbc.query(sql.strip() + RETURNING, NUMBERS, args);
        return rows.stream().findFirst();
    }
}
