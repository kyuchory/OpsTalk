package com.opstalk.projector.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.Snapshot;
import com.opstalk.common.inbox.InboxGuard;
import com.opstalk.projector.infra.StockSnapshotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** stock-events → readmodel.stock_snapshot (docs/09 3·4장) */
@Slf4j
@Service
@RequiredArgsConstructor
public class StockProjection {

    private final InboxGuard inbox;
    private final StockSnapshotRepository stockSnapshot;

    /**
     * StockReserved·Released·Shipped·Received 의 snapshot 으로 덮어씁니다. snapshot 이 없는 이벤트
     * (StockReserveFailed: 수량 변화 없음)는 기록만 하고 넘어갑니다.
     *
     * @return 반영했으면 true, 중복·옛 버전·수치 없는 이벤트면 false
     */
    @Transactional
    public boolean apply(EventEnvelope e) {
        if (!inbox.tryMarkProcessed(e)) {
            return false;
        }
        JsonNode payload = e.payload();
        JsonNode s = payload.get("snapshot");
        if (s == null || s.isNull()) {
            return false;
        }
        String sku = payload.get("sku").asText();
        Snapshot snapshot =
                new Snapshot(
                        s.get("onHand").asInt(),
                        s.get("reserved").asInt(),
                        s.get("available").asInt(),
                        s.get("stockVersion").asLong());
        // productName 은 StockReceived 에만 있음
        String productName = payload.path("productName").asText(null);

        boolean applied =
                stockSnapshot.upsertIfNewer(sku, productName, snapshot, e.occurredAt()) == 1;
        if (applied) {
            log.info(
                    "재고 현황 반영 sku={} available={} stockVersion={}",
                    sku,
                    snapshot.available(),
                    snapshot.stockVersion());
        } else {
            log.info(
                    "옛 재고 이벤트 무시 sku={} stockVersion={} eventType={}",
                    sku,
                    snapshot.stockVersion(),
                    e.eventType());
        }
        return applied;
    }
}
