package com.opstalk.stock.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.opstalk.common.event.EnvelopeReader;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventTypes;
import com.opstalk.common.event.Snapshot;
import com.opstalk.common.event.Topics;
import com.opstalk.common.event.payload.OrderCancelledPayload;
import com.opstalk.common.event.payload.OrderShippedPayload;
import com.opstalk.common.event.payload.StockReleasedPayload;
import com.opstalk.common.event.payload.StockReserveFailedPayload;
import com.opstalk.common.event.payload.StockReservedPayload;
import com.opstalk.common.event.payload.StockShippedPayload;
import com.opstalk.common.event.type.StockShortReason;
import com.opstalk.common.inbox.InboxGuard;
import com.opstalk.common.outbox.OutboxAppender;
import com.opstalk.stock.domain.Stock;
import com.opstalk.stock.domain.StockNumbers;
import com.opstalk.stock.domain.StockReservation;
import com.opstalk.stock.infra.LockTimeouts;
import com.opstalk.stock.infra.ProductRepository;
import com.opstalk.stock.infra.StockRepository;
import com.opstalk.stock.infra.StockReservationRepository;
import java.time.Clock;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 재고 측 Saga (docs/03 2장 표, docs/05, docs/07 4장). 주문 이벤트를 받아 예약·해제·출고 차감하고 결과를 stock-events 로 알립니다.
 *
 * <ul>
 *   <li>모든 메서드는 {@link InboxGuard} 로 시작합니다. 같은 이벤트가 다시 와도 한 번만 처리합니다.
 *   <li>잠금 순서는 항상 stock_reservation(비관적 락) → stock(조건부 UPDATE). 교착 상태를 막습니다.
 *   <li>결과 이벤트는 같은 트랜잭션에서 outbox 에 기록합니다. 키는 orderId 라 주문 서비스에 순서대로 도착합니다.
 *   <li>늦게·중복으로 온 이벤트는 예외가 아니라 무시하고 정상 종료합니다 (docs/14 3.3).
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReservationService {

    private final InboxGuard inbox;
    private final OutboxAppender outbox;
    private final EnvelopeReader envelopeReader;
    private final StockReservationRepository reservations;
    private final StockRepository stocks;
    private final ProductRepository products;
    private final LockTimeouts lockTimeouts;
    private final Clock clock;

    /** OrderCreated · OrderRetryRequested → 예약 */
    @Transactional
    public void reserve(EventEnvelope e) {
        if (!inbox.tryMarkProcessed(e)) {
            return;
        }
        lockTimeouts.limit(LockTimeouts.SAGA);
        ReserveCommand c = ReserveCommand.from(e.payload());

        // 1) 이 주문의 예약 행 (있으면 잠금)
        Optional<StockReservation> existing = reservations.findByIdForUpdate(c.orderId());
        if (existing.isPresent()) {
            StockReservation r = existing.get();
            if (r.isReserved()) {
                // 이미 예약됨: 수량은 그대로 두고 결과만 다시 알림 (주문이 이미 확정이면 주문 쪽이 무시)
                log.info("이미 예약된 주문, 결과 재발행 orderId={}", c.orderId());
                publishReserved(c, currentSnapshot(c.sku()), e);
            } else {
                log.info("예약 무시 orderId={} status={}", c.orderId(), r.getStatus());
            }
            return;
        }

        // 2) 품목 확인
        if (!products.existsById(c.sku())) {
            publishFailed(c, StockShortReason.UNKNOWN_SKU, null, e);
            return;
        }

        // 3) 조건부 UPDATE 한 문장으로 예약 시도
        Optional<StockNumbers> reserved = stocks.reserveIfAvailable(c.sku(), c.quantity());
        if (reserved.isPresent()) {
            reservations.save(
                    StockReservation.reserved(c.orderId(), c.sku(), c.quantity(), clock.instant()));
            publishReserved(c, reserved.get().toSnapshot(), e);
        } else {
            publishFailed(
                    c, StockShortReason.INSUFFICIENT, currentSnapshot(c.sku()).available(), e);
        }
    }

    /** OrderCancelled → 예약 해제 (보상) */
    @Transactional
    public void release(EventEnvelope e) {
        if (!inbox.tryMarkProcessed(e)) {
            return;
        }
        lockTimeouts.limit(LockTimeouts.SAGA);
        OrderCancelledPayload p = envelopeReader.payload(e, OrderCancelledPayload.class);

        Optional<StockReservation> found = reservations.findByIdForUpdate(p.orderId());
        if (found.isEmpty()) {
            saveTombstone(p.orderId(), p.sku());
            return;
        }
        StockReservation r = found.get();
        if (!r.release(clock.instant())) {
            log.info("해제 무시 orderId={} status={}", p.orderId(), r.getStatus());
            return;
        }
        StockNumbers numbers = requireNumbers(stocks.release(r.getSku(), r.getQuantity()), r);
        outbox.append(
                Topics.STOCK_EVENTS,
                key(p.orderId()),
                EventTypes.STOCK_RELEASED,
                new StockReleasedPayload(
                        p.orderId(), r.getSku(), r.getQuantity(), numbers.toSnapshot()),
                e.operatorId());
        log.info("예약 해제 orderId={} sku={} quantity={}", p.orderId(), r.getSku(), r.getQuantity());
    }

    /** OrderShipped → 실재고·예약 차감 */
    @Transactional
    public void ship(EventEnvelope e) {
        if (!inbox.tryMarkProcessed(e)) {
            return;
        }
        lockTimeouts.limit(LockTimeouts.SAGA);
        OrderShippedPayload p = envelopeReader.payload(e, OrderShippedPayload.class);

        StockReservation r = reservations.findByIdForUpdate(p.orderId()).orElse(null);
        if (r == null || !r.ship(clock.instant())) {
            // 확정(=예약 성공)된 주문만 출고되므로 생기면 안 되는 상황. 조용히 넘기지 않고 재시도 후 로그로 남김 (docs/03 2장)
            log.error(
                    "출고할 예약이 없음 orderId={} status={}",
                    p.orderId(),
                    r == null ? "없음" : r.getStatus());
            throw new IllegalStateException("출고할 예약이 없습니다: orderId=" + p.orderId());
        }
        StockNumbers numbers = requireNumbers(stocks.ship(r.getSku(), r.getQuantity()), r);
        outbox.append(
                Topics.STOCK_EVENTS,
                key(p.orderId()),
                EventTypes.STOCK_SHIPPED,
                new StockShippedPayload(
                        p.orderId(), r.getSku(), r.getQuantity(), numbers.toSnapshot()),
                e.operatorId());
        log.info("출고 차감 orderId={} sku={} quantity={}", p.orderId(), r.getSku(), r.getQuantity());
    }

    private void saveTombstone(long orderId, String sku) {
        if (!products.existsById(sku)) {
            // 없는 품목 주문(UNKNOWN_SKU 보류)의 취소: 뒤늦은 예약도 UNKNOWN_SKU 로 실패하므로 방어행이 필요 없음.
            // (방어행을 만들면 product FK 위반)
            log.info("없는 품목 주문 취소, 방어행 생략 orderId={} sku={}", orderId, sku);
            return;
        }
        reservations.save(StockReservation.releasedTombstone(orderId, sku, clock.instant()));
        log.info("예약 전 취소 도착, 방어행 생성 orderId={}", orderId);
    }

    private void publishReserved(ReserveCommand c, Snapshot snapshot, EventEnvelope e) {
        outbox.append(
                Topics.STOCK_EVENTS,
                key(c.orderId()),
                EventTypes.STOCK_RESERVED,
                new StockReservedPayload(c.orderId(), c.sku(), c.quantity(), snapshot),
                e.operatorId());
        log.info("예약 orderId={} sku={} quantity={}", c.orderId(), c.sku(), c.quantity());
    }

    private void publishFailed(
            ReserveCommand c, StockShortReason reason, Integer available, EventEnvelope e) {
        outbox.append(
                Topics.STOCK_EVENTS,
                key(c.orderId()),
                EventTypes.STOCK_RESERVE_FAILED,
                new StockReserveFailedPayload(
                        c.orderId(), c.sku(), c.quantity(), reason, available),
                e.operatorId());
        log.warn(
                "재고 예약 실패 orderId={} sku={} quantity={} reason={} available={}",
                c.orderId(),
                c.sku(),
                c.quantity(),
                reason,
                available);
    }

    private Snapshot currentSnapshot(String sku) {
        Stock stock = stocks.findById(sku).orElseThrow();
        return Snapshot.of(stock.getOnHand(), stock.getReserved(), stock.getVersion());
    }

    private static StockNumbers requireNumbers(Optional<StockNumbers> numbers, StockReservation r) {
        // 예약 행이 product FK 를 가지므로 stock 행이 없을 수 없음
        return numbers.orElseThrow(
                () -> new IllegalStateException("재고 행이 없습니다: sku=" + r.getSku()));
    }

    private static String key(long orderId) {
        return String.valueOf(orderId);
    }

    /** OrderCreated·OrderRetryRequested 공통 필드 (두 페이로드 모두 orderId, sku, quantity 를 가짐) */
    record ReserveCommand(long orderId, String sku, int quantity) {
        static ReserveCommand from(JsonNode payload) {
            return new ReserveCommand(
                    payload.get("orderId").asLong(),
                    payload.get("sku").asText(),
                    payload.get("quantity").asInt());
        }
    }
}
