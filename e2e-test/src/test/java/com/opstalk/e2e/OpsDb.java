package com.opstalk.e2e;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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

    /**
     * 이미 보낸 이벤트를 <b>같은 eventId 로</b> 다시 보내게 합니다. 릴레이가 전송한 뒤 published_at 을 기록하기 전에 죽은 상황과 같습니다
     * (docs/07 8.2).
     *
     * @return 다시 보낼 이벤트 수 (주문 + 재고)
     */
    int republish(long orderId) {
        String where = " SET published_at = NULL WHERE message_key = ?";
        String key = String.valueOf(orderId);
        return update("UPDATE order_svc.outbox" + where, key)
                + update("UPDATE stock_svc.outbox" + where, key);
    }

    /**
     * 그 품목의 첫 입고 이벤트를 새 eventId 로 다시 보냅니다. 중복 제거에 걸리지 않으므로, 옛 stockVersion 이 늦게 도착한 상황이 됩니다.
     *
     * @return 새 eventId
     */
    UUID sendOldReceiptLate(String sku) {
        UUID eventId = UUID.randomUUID();
        int rows =
                update(
                        """
                        INSERT INTO stock_svc.outbox (event_id, event_type, topic, message_key, payload)
                        SELECT ?, event_type, topic, message_key,
                               jsonb_set(payload, '{eventId}', to_jsonb(?::text))
                          FROM stock_svc.outbox
                         WHERE event_type = 'StockReceived' AND message_key = ?
                         ORDER BY id
                         LIMIT 1
                        """,
                        eventId,
                        eventId.toString(),
                        sku);
        if (rows != 1) {
            throw new IllegalStateException("입고 이벤트가 없습니다: " + sku);
        }
        return eventId;
    }

    /** 프로젝터가 이 이벤트를 처리했는지 */
    boolean projected(UUID eventId) {
        return number("SELECT count(*) FROM readmodel.processed_events WHERE event_id = ?", eventId)
                == 1;
    }

    /** 주문 서비스·재고 서비스가 이 주문으로 발행한 이벤트 종류 (발행 순) */
    List<String> orderEvents(long orderId) {
        return strings(
                "SELECT event_type FROM order_svc.outbox WHERE message_key = ? ORDER BY id",
                String.valueOf(orderId));
    }

    List<String> stockEvents(long orderId) {
        return strings(
                "SELECT event_type FROM stock_svc.outbox WHERE message_key = ? ORDER BY id",
                String.valueOf(orderId));
    }

    /** 대기 시작 시각을 앞당겨 타임아웃(10분)을 기다리지 않게 함 */
    void agePending(long orderId, int minutes) {
        update(
                "UPDATE order_svc.orders SET pending_since = now() - make_interval(mins => ?)"
                        + " WHERE order_id = ?",
                minutes,
                orderId);
    }

    /** LLM 없이 출고 확인 카드를 만듦 (주문마다 항목 하나, 5분 안에 확인) */
    UUID createShipAction(long operatorId, long... orderIds) {
        UUID conversationId = UUID.randomUUID();
        UUID actionId = UUID.randomUUID();
        update(
                "INSERT INTO agent_svc.conversation (conversation_id, operator_id, title)"
                        + " VALUES (?, ?, '[E2E] 확인 카드')",
                conversationId,
                operatorId);
        update(
                """
                INSERT INTO agent_svc.pending_action
                       (action_id, conversation_id, operator_id, action_type, preview, status, expires_at)
                VALUES (?, ?, ?, 'SHIP', '[E2E] 출고할까요?', 'PROPOSED', now() + interval '5 minutes')
                """,
                actionId,
                conversationId,
                operatorId);
        for (int i = 0; i < orderIds.length; i++) {
            update(
                    """
                    INSERT INTO agent_svc.pending_action_item (action_id, item_no, params, display_text)
                    VALUES (?, ?, jsonb_build_object('orderId', ?::bigint), ?)
                    """,
                    actionId,
                    i + 1,
                    orderIds[i],
                    "주문 " + orderIds[i]);
        }
        return actionId;
    }

    private int update(String sql, Object... args) {
        try (Connection c = connect();
                PreparedStatement ps = prepare(c, sql, args)) {
            return ps.executeUpdate();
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
