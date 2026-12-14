package com.opstalk.e2e;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * 테스트 준비(품목 만들기)와 불변식 검사(docs/13 3장)용 DB 접속. postgres 관리자 계정으로 각 서비스 스키마를 직접 봅니다.
 *
 * <p>품목은 API 로 만들 수 없어서 stock_svc.product·stock 에 직접 넣습니다(재고 0). 재고는 입고 API 로 채웁니다.
 */
final class OpsDb {

    private final String url;
    private final String user;
    private final String password;

    OpsDb(String url, String user, String password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }

    /** 재고 0 인 새 품목 */
    void createProduct(String sku, String name) {
        update("INSERT INTO stock_svc.product (sku, name) VALUES (?, ?)", sku, name);
        update("INSERT INTO stock_svc.stock (sku, on_hand, reserved) VALUES (?, 0, 0)", sku);
    }

    /** 불변식 1: 재고 예약 합계 = RESERVED 예약 행 수량 합. 어긋난 품목 목록(정상이면 빈 목록) */
    List<String> reservedMismatches(String skuPrefix) {
        return strings(
                """
                SELECT s.sku || ' reserved=' || s.reserved || ' rows=' ||
                       COALESCE(SUM(r.quantity) FILTER (WHERE r.status = 'RESERVED'), 0)
                  FROM stock_svc.stock s
                  LEFT JOIN stock_svc.stock_reservation r ON r.sku = s.sku
                 WHERE s.sku LIKE ?
                 GROUP BY s.sku, s.reserved
                HAVING s.reserved <> COALESCE(SUM(r.quantity) FILTER (WHERE r.status = 'RESERVED'), 0)
                """,
                skuPrefix + "%");
    }

    /** 불변식 2: 미발행 outbox 수 (주문 + 재고) */
    long unpublishedOutbox() {
        return number(
                "SELECT (SELECT count(*) FROM order_svc.outbox WHERE published_at IS NULL)"
                        + " + (SELECT count(*) FROM stock_svc.outbox WHERE published_at IS NULL)");
    }

    /** 주문의 재고 예약 행 상태 (없으면 null) */
    String reservationStatus(long orderId) {
        List<String> rows =
                strings(
                        "SELECT status || ':' || quantity FROM stock_svc.stock_reservation"
                                + " WHERE order_id = ?",
                        orderId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void update(String sql, Object... args) {
        try (Connection c = connect();
                PreparedStatement ps = prepare(c, sql, args)) {
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private long number(String sql, Object... args) {
        try (Connection c = connect();
                PreparedStatement ps = prepare(c, sql, args);
                ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<String> strings(String sql, Object... args) {
        try (Connection c = connect();
                PreparedStatement ps = prepare(c, sql, args);
                ResultSet rs = ps.executeQuery()) {
            List<String> result = new ArrayList<>();
            while (rs.next()) {
                result.add(rs.getString(1));
            }
            return result;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private Connection connect() throws SQLException {
        if (password == null) {
            throw new IllegalStateException(
                    "E2E_DB_PASSWORD 가 없습니다. infra/.env 의 POSTGRES_PASSWORD 를 쓰거나 환경 변수로 주세요.");
        }
        return DriverManager.getConnection(url, user, password);
    }

    private static PreparedStatement prepare(Connection c, String sql, Object... args)
            throws SQLException {
        PreparedStatement ps = c.prepareStatement(sql);
        for (int i = 0; i < args.length; i++) {
            ps.setObject(i + 1, args[i]);
        }
        return ps;
    }
}
