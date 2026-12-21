package com.opstalk.projector.infra;

import com.opstalk.common.event.Snapshot;
import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** readmodel.stock_snapshot 쓰기 (docs/09 3장) */
@Repository
@RequiredArgsConstructor
public class StockSnapshotRepository {

    private final JdbcTemplate jdbc;

    /**
     * 이벤트의 최종 수치로 덮어씁니다(변화량을 더하지 않음). <b>stock_version 이 지금보다 클 때만</b> 반영합니다.
     *
     * <p>재고 이벤트는 키가 sku(입고)·orderId(예약 등)로 섞여 같은 품목이라도 순서가 바뀔 수 있기 때문입니다.
     *
     * @param productName 모르면 null (기존 값 유지)
     * @return 반영했으면 1, 옛 버전이라 무시했으면 0
     */
    public int upsertIfNewer(String sku, String productName, Snapshot s, Instant at) {
        return jdbc.update(
                """
                INSERT INTO stock_snapshot
                    (sku, product_name, on_hand, reserved, available, stock_version, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (sku) DO UPDATE SET
                    product_name  = COALESCE(EXCLUDED.product_name, stock_snapshot.product_name),
                    on_hand       = EXCLUDED.on_hand,
                    reserved      = EXCLUDED.reserved,
                    available     = EXCLUDED.available,
                    stock_version = EXCLUDED.stock_version,
                    updated_at    = EXCLUDED.updated_at
                WHERE stock_snapshot.stock_version < EXCLUDED.stock_version
                """,
                sku,
                productName,
                s.onHand(),
                s.reserved(),
                s.available(),
                s.stockVersion(),
                Timestamp.from(at));
    }

    /** 품목명이 비어 있으면 채움. 행이 없으면 만들지 않음 (수치를 모르므로) */
    public void fillProductNameIfMissing(String sku, String productName) {
        jdbc.update(
                "UPDATE stock_snapshot SET product_name = ? WHERE sku = ? AND product_name IS NULL",
                productName,
                sku);
    }
}
