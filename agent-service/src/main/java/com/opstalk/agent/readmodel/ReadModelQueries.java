package com.opstalk.agent.readmodel;

import com.opstalk.common.event.type.CustomerGrade;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import com.opstalk.common.web.PageResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * readModel 조회 (docs/09 5장). 에이전트 도구와 현황 화면(/agent/views/*)이 같은 쿼리를 씁니다.
 *
 * <p>agent_user 는 readmodel 스키마를 SELECT 만 할 수 있습니다 (00-init). 값은 원본보다 0.5~2초 늦을 수 있습니다.
 *
 * <p>조건이 없을 때 {@code :x IS NULL OR ...} 대신 WHERE 를 조립합니다. PostgreSQL 은 null 파라미터의 타입을 추론하지 못해 오류가
 * 납니다.
 */
@Component
@RequiredArgsConstructor
public class ReadModelQueries {

    private final NamedParameterJdbcTemplate jdbc;

    /** list_stock: availableBelow 를 주면 가용재고가 그보다 적은 품목만. 가용 적은 순 */
    public List<StockRow> listStock(Integer availableBelow) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        StringBuilder sql =
                new StringBuilder(
                        "SELECT sku, product_name, on_hand, reserved, available, updated_at"
                                + " FROM readmodel.stock_snapshot");
        if (availableBelow != null) {
            sql.append(" WHERE available < :availableBelow");
            params.addValue("availableBelow", availableBelow);
        }
        sql.append(" ORDER BY available, sku");
        return jdbc.query(
                sql.toString(),
                params,
                (rs, n) ->
                        new StockRow(
                                rs.getString("sku"),
                                rs.getString("product_name"),
                                rs.getInt("on_hand"),
                                rs.getInt("reserved"),
                                rs.getInt("available"),
                                instant(rs, "updated_at")));
    }

    /** search_orders: 상태 일치, 품목 코드 일치 또는 품목 이름 부분 일치, 거래처 이름 부분 일치. 최근 접수 순 */
    public PageResponse<OrderStatusRow> searchOrders(
            OrderStatus status, String sku, String customer, int page, int size) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        List<String> where = new ArrayList<>();
        if (status != null) {
            where.add("status = :status");
            params.addValue("status", status.name());
        }
        if (sku != null && !sku.isBlank()) {
            where.add(productFilter("", sku, params));
        }
        if (customer != null && !customer.isBlank()) {
            where.add("customer_name ILIKE :customer ESCAPE '\\'");
            params.addValue("customer", "%" + escapeLike(customer.strip()) + "%");
        }
        String filter = where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where);

        Long total =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM readmodel.order_status" + filter, params, Long.class);
        params.addValue("limit", size).addValue("offset", (long) page * size);
        List<OrderStatusRow> content =
                jdbc.query(
                        "SELECT order_id, customer_id, customer_name, customer_grade, sku,"
                                + " product_name, quantity, status, short_reason, created_at,"
                                + " updated_at FROM readmodel.order_status"
                                + filter
                                + " ORDER BY created_at DESC, order_id DESC"
                                + " LIMIT :limit OFFSET :offset",
                        params,
                        (rs, n) ->
                                new OrderStatusRow(
                                        rs.getLong("order_id"),
                                        rs.getLong("customer_id"),
                                        rs.getString("customer_name"),
                                        CustomerGrade.valueOf(rs.getString("customer_grade")),
                                        rs.getString("sku"),
                                        rs.getString("product_name"),
                                        rs.getInt("quantity"),
                                        OrderStatus.valueOf(rs.getString("status")),
                                        shortReason(rs.getString("short_reason")),
                                        instant(rs, "created_at"),
                                        instant(rs, "updated_at")));
        return new PageResponse<>(content, page, size, total == null ? 0 : total);
    }

    /**
     * 품목 조건: 코드가 같거나 이름에 들어 있음. 모델이 앞 대화의 품목 이름("무선 바코드 스캐너")을 코드 칸에 넣어도 찾게 한다 (docs/ai-eval.md
     * 5.5)
     */
    private static String productFilter(
            String alias, String product, MapSqlParameterSource params) {
        params.addValue("sku", product.strip());
        params.addValue("productName", "%" + escapeLike(product.strip()) + "%");
        return "("
                + alias
                + "sku = :sku OR "
                + alias
                + "product_name ILIKE :productName ESCAPE '\\')";
    }

    /** find_stock_short_orders: 보류 주문 + 가용재고 + 거래처 등급. 우선 거래처 먼저, 그다음 접수 순 (정책 3항) */
    public List<StockShortOrderRow> findStockShortOrders(String sku, int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource("limit", limit);
        StringBuilder sql =
                new StringBuilder(
                        "SELECT o.order_id, o.customer_name, o.customer_grade, o.sku,"
                            + " o.product_name, o.quantity, o.created_at, s.available FROM"
                            + " readmodel.order_status o LEFT JOIN readmodel.stock_snapshot s ON"
                            + " s.sku = o.sku WHERE o.status = 'STOCK_SHORT'");
        if (sku != null && !sku.isBlank()) {
            sql.append(" AND ").append(productFilter("o.", sku, params));
        }
        sql.append(
                " ORDER BY (o.customer_grade = 'PRIORITY') DESC, o.created_at, o.order_id"
                        + " LIMIT :limit");
        return jdbc.query(
                sql.toString(),
                params,
                (rs, n) ->
                        new StockShortOrderRow(
                                rs.getLong("order_id"),
                                rs.getString("customer_name"),
                                CustomerGrade.valueOf(rs.getString("customer_grade")),
                                rs.getString("sku"),
                                rs.getString("product_name"),
                                rs.getInt("quantity"),
                                instant(rs, "created_at"),
                                rs.getObject("available", Integer.class)));
    }

    /** 품목 하나에 걸린 재고 부족 보류 주문 (get_stock 이 원본 재고와 함께 알려 줌) */
    public StockShortage stockShortOf(String sku) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) AS short_orders, COALESCE(SUM(quantity), 0) AS short_qty"
                        + " FROM readmodel.order_status"
                        + " WHERE status = 'STOCK_SHORT' AND sku = :sku",
                new MapSqlParameterSource("sku", sku),
                (rs, n) -> new StockShortage(rs.getLong("short_orders"), rs.getLong("short_qty")));
    }

    /** summarize_stock_short: 품목별 보류 건수·수량 vs 가용. 보류 수량 많은 순 */
    public List<StockShortSummaryRow> summarizeStockShort() {
        return jdbc.query(
                "SELECT o.sku, MAX(o.product_name) AS product_name, COUNT(*) AS short_orders,"
                        + " SUM(o.quantity) AS short_qty, MAX(s.available) AS available"
                        + " FROM readmodel.order_status o"
                        + " LEFT JOIN readmodel.stock_snapshot s ON s.sku = o.sku"
                        + " WHERE o.status = 'STOCK_SHORT'"
                        + " GROUP BY o.sku"
                        + " ORDER BY short_qty DESC, o.sku",
                (rs, n) ->
                        new StockShortSummaryRow(
                                rs.getString("sku"),
                                rs.getString("product_name"),
                                rs.getLong("short_orders"),
                                rs.getLong("short_qty"),
                                rs.getObject("available", Integer.class)));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static StockShortReason shortReason(String value) {
        return value == null ? null : StockShortReason.valueOf(value);
    }

    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
