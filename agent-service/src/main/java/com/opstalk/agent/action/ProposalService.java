package com.opstalk.agent.action;

import com.opstalk.agent.action.Proposal.Excluded;
import com.opstalk.agent.action.Proposal.NotProposed;
import com.opstalk.agent.action.Proposal.Proposed;
import com.opstalk.agent.client.CustomerView;
import com.opstalk.agent.client.OrderClient;
import com.opstalk.agent.client.OrderView;
import com.opstalk.agent.client.StockClient;
import com.opstalk.agent.client.StockView;
import com.opstalk.agent.config.ActionProperties;
import com.opstalk.common.event.type.OrderStatus;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 작업 제안 → 원본 재검증 → 확인 카드 저장 (docs/08 7.1).
 *
 * <p>LLM 이 본 값을 믿지 않고 주문·재고 원본을 다시 조회해 대상을 거릅니다. 실행할 때도 서비스가 상태를 다시 검사하므로, 여기서는 "지금 보기에 할 수 있는 것만
 * 카드에 올리는" 단계입니다. 원본 조회는 트랜잭션 밖에서 하고, 저장만 짧게 합니다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProposalService {

    static final int MEMO_MAX = 200;
    static final int BASIS_MAX = 5;

    private static final Map<OrderStatus, String> STATUS_LABELS =
            Map.of(
                    OrderStatus.PENDING, "처리 중",
                    OrderStatus.CONFIRMED, "확정",
                    OrderStatus.STOCK_SHORT, "재고 부족 보류",
                    OrderStatus.SHIPPED, "출고 완료",
                    OrderStatus.CANCELLED, "취소",
                    OrderStatus.TIMEOUT, "시간 초과 취소");

    private final OrderClient orderClient;
    private final StockClient stockClient;
    private final PendingActionRepository actions;
    private final ActionProperties properties;
    private final Clock clock;

    /** 제안한 대화와 운영자 (ToolContext 에서 꺼냄) */
    public record Proposer(UUID conversationId, long operatorId) {}

    /** 주문 등록 제안의 품목 한 줄 */
    public record OrderLine(String sku, Integer qty) {}

    // ---- ORDER ----

    /** 거래처 존재(이름이 한 거래처로 정해짐), 품목 존재, 수량 > 0. 가용이 모자라면 "보류될 수 있음" 경고 */
    public Proposal proposeOrder(
            Proposer proposer, String customerName, List<OrderLine> lines, List<Basis> basis) {
        if (isBlank(customerName)) {
            return NotProposed.of("거래처 이름이 비어 있습니다. 어느 거래처 주문인지 물어봐야 합니다.");
        }
        List<OrderLine> valid =
                lines == null ? List.of() : lines.stream().filter(Objects::nonNull).toList();
        if (valid.isEmpty()) {
            return NotProposed.of("주문할 품목이 없습니다.");
        }
        if (valid.size() > properties.maxItems()) {
            return tooMany();
        }
        for (OrderLine line : valid) {
            if (isBlank(line.sku()) || line.qty() == null || line.qty() <= 0) {
                return NotProposed.of("품목 코드와 1 이상의 수량이 모두 필요합니다. 불분명하면 사용자에게 물어봐야 합니다.");
            }
        }

        String name = customerName.strip();
        List<CustomerView> candidates = orderClient.findCustomers(name);
        Optional<CustomerView> customer = pickCustomer(name, candidates);
        if (candidates.isEmpty()) {
            return NotProposed.of(
                    "거래처 '" + name + "' 을(를) 찾지 못했습니다. find_customer 로 이름을 확인해야 합니다.");
        }
        if (customer.isEmpty()) {
            return new NotProposed(
                    "거래처 '" + name + "' 에 맞는 거래처가 여러 개입니다. 어느 거래처인지 사용자에게 확인해야 합니다.",
                    List.of(),
                    candidates);
        }

        Map<String, StockView> stocks = stocks(valid.stream().map(l -> l.sku().strip()).toList());
        List<String> unknown =
                valid.stream()
                        .map(l -> l.sku().strip())
                        .distinct()
                        .filter(sku -> !stocks.containsKey(sku))
                        .toList();
        if (!unknown.isEmpty()) {
            return NotProposed.of(
                    "등록되지 않은 품목: "
                            + String.join(", ", unknown)
                            + ". search_products 로 품목 코드를 확인해야 합니다.");
        }

        CustomerView c = customer.get();
        Map<String, Integer> remaining = available(stocks);
        List<PendingAction.Line> items = new ArrayList<>();
        for (OrderLine line : valid) {
            String sku = line.sku().strip();
            StockView stock = stocks.get(sku);
            items.add(
                    new PendingAction.Line(
                            ItemParams.order(c.customerId(), sku, stock.productName(), line.qty()),
                            "%s · %s %s · %d개"
                                    .formatted(c.name(), sku, stock.productName(), line.qty()),
                            reserveWarning(remaining, sku, line.qty(), "보류될 수 있음")));
        }
        String preview =
                items.size() == 1
                        ? "%s 주문을 등록할까요?".formatted(c.name())
                        : "%s 주문 %d건을 등록할까요?".formatted(c.name(), items.size());
        return save(proposer, ActionType.ORDER, preview, items, basis, List.of());
    }

    // ---- RECEIVE ----

    /** 품목 존재, 수량 > 0 */
    public Proposal proposeReceive(
            Proposer proposer, String sku, Integer qty, String memo, List<Basis> basis) {
        if (isBlank(sku) || qty == null || qty <= 0) {
            return NotProposed.of("품목 코드와 1 이상의 수량이 모두 필요합니다. 불분명하면 사용자에게 물어봐야 합니다.");
        }
        String m = normalizeMemo(memo);
        if (m != null && m.length() > MEMO_MAX) {
            return NotProposed.of("메모는 " + MEMO_MAX + "자까지 쓸 수 있습니다.");
        }
        String code = sku.strip();
        Optional<StockView> stock = stockClient.get(code);
        if (stock.isEmpty()) {
            return NotProposed.of("등록되지 않은 품목: " + code + ". search_products 로 품목 코드를 확인해야 합니다.");
        }
        List<PendingAction.Line> items =
                List.of(
                        new PendingAction.Line(
                                ItemParams.receive(code, qty, m),
                                "%s %s · %d개 입고".formatted(code, stock.get().productName(), qty),
                                null));
        return save(
                proposer,
                ActionType.RECEIVE,
                "%s %d개를 입고할까요?".formatted(code, qty),
                items,
                basis,
                List.of());
    }

    // ---- RETRY · SHIP · CANCEL ----

    /** STOCK_SHORT 만. 가용 재고를 순서대로 차감해 보며 모자라는 항목에 경고 */
    public Proposal proposeRetry(Proposer proposer, List<Long> orderIds, List<Basis> basis) {
        return forOrders(
                proposer,
                ActionType.RETRY,
                orderIds,
                Set.of(OrderStatus.STOCK_SHORT),
                "재처리",
                null,
                this::retryWarnings,
                n -> "보류 주문 %d건을 재처리할까요?".formatted(n),
                basis);
    }

    /** CONFIRMED 만 */
    public Proposal proposeShip(Proposer proposer, List<Long> orderIds, List<Basis> basis) {
        return forOrders(
                proposer,
                ActionType.SHIP,
                orderIds,
                Set.of(OrderStatus.CONFIRMED),
                "출고",
                null,
                orders -> Map.of(),
                n -> "확정 주문 %d건을 출고할까요?".formatted(n),
                basis);
    }

    /** PENDING·STOCK_SHORT·CONFIRMED 만 (docs/03 취소 가능 상태) */
    public Proposal proposeCancel(
            Proposer proposer, List<Long> orderIds, String memo, List<Basis> basis) {
        String m = normalizeMemo(memo);
        if (m != null && m.length() > MEMO_MAX) {
            return NotProposed.of("취소 메모는 " + MEMO_MAX + "자까지 쓸 수 있습니다.");
        }
        return forOrders(
                proposer,
                ActionType.CANCEL,
                orderIds,
                Set.of(OrderStatus.PENDING, OrderStatus.STOCK_SHORT, OrderStatus.CONFIRMED),
                "취소",
                m,
                orders -> Map.of(),
                n -> "주문 %d건을 취소할까요?".formatted(n),
                basis);
    }

    private Proposal forOrders(
            Proposer proposer,
            ActionType type,
            List<Long> orderIds,
            Set<OrderStatus> allowed,
            String verb,
            String memo,
            Function<List<OrderView>, Map<Long, String>> warnings,
            Function<Integer, String> preview,
            List<Basis> basis) {
        List<Long> ids =
                orderIds == null
                        ? List.of()
                        : List.copyOf(
                                orderIds.stream()
                                        .filter(Objects::nonNull)
                                        .collect(Collectors.toCollection(LinkedHashSet::new)));
        if (ids.isEmpty()) {
            return NotProposed.of("주문 번호가 비어 있습니다.");
        }
        if (ids.size() > properties.maxItems()) {
            return tooMany();
        }

        Map<Long, OrderView> found =
                orderClient.getAll(ids).stream()
                        .collect(Collectors.toMap(OrderView::orderId, o -> o, (a, b) -> a));
        List<OrderView> targets = new ArrayList<>();
        List<Excluded> excluded = new ArrayList<>();
        for (long id : ids) {
            OrderView o = found.get(id);
            if (o == null) {
                excluded.add(new Excluded("주문 " + id, "없는 주문"));
            } else if (!allowed.contains(o.status())) {
                excluded.add(
                        new Excluded(
                                "주문 " + id,
                                "현재 상태(%s)에서는 %s할 수 없음".formatted(label(o.status()), verb)));
            } else {
                targets.add(o);
            }
        }
        if (targets.isEmpty()) {
            return NotProposed.of(verb + "할 수 있는 주문이 없습니다.", excluded);
        }

        Map<Long, String> warningByOrder = warnings.apply(targets);
        List<PendingAction.Line> items =
                targets.stream()
                        .map(
                                o ->
                                        new PendingAction.Line(
                                                ItemParams.forOrder(o.orderId(), memo),
                                                "%s · 주문 %d · %s %d개"
                                                        .formatted(
                                                                o.customerName(),
                                                                o.orderId(),
                                                                o.sku(),
                                                                o.quantity()),
                                                warningByOrder.get(o.orderId())))
                        .toList();
        return save(proposer, type, preview.apply(items.size()), items, basis, excluded);
    }

    /** 재처리 순서대로 가용 재고를 차감. 모자란 주문은 차감하지 않음 (재고 서비스도 그 주문만 다시 보류함) */
    private Map<Long, String> retryWarnings(List<OrderView> orders) {
        Map<String, StockView> stocks = stocks(orders.stream().map(OrderView::sku).toList());
        Map<String, Integer> remaining = available(stocks);
        Map<Long, String> warnings = new HashMap<>();
        for (OrderView o : orders) {
            String warning =
                    stocks.containsKey(o.sku())
                            ? reserveWarning(remaining, o.sku(), o.quantity(), "다시 보류될 수 있음")
                            : "등록되지 않은 품목 → 다시 보류됨";
            if (warning != null) {
                warnings.put(o.orderId(), warning);
            }
        }
        return warnings;
    }

    // ---- 공통 ----

    private Proposal save(
            Proposer proposer,
            ActionType type,
            String preview,
            List<PendingAction.Line> items,
            List<Basis> basis,
            List<Excluded> excluded) {
        PendingAction action =
                actions.save(
                        PendingAction.propose(
                                proposer.conversationId(),
                                proposer.operatorId(),
                                type,
                                preview,
                                items,
                                cleanBasis(basis),
                                clock.instant(),
                                properties.ttl()));
        log.info(
                "확인 작업 제안 actionId={} type={} items={} excluded={}",
                action.getActionId(),
                type,
                items.size(),
                excluded.size());
        return new Proposed(action, excluded);
    }

    /** 이름이 정확히 같은 거래처가 하나면 그것, 아니면 후보가 하나일 때만 */
    private static Optional<CustomerView> pickCustomer(String name, List<CustomerView> candidates) {
        List<CustomerView> exact = candidates.stream().filter(c -> c.name().equals(name)).toList();
        if (exact.size() == 1) {
            return Optional.of(exact.get(0));
        }
        return candidates.size() == 1 ? Optional.of(candidates.get(0)) : Optional.empty();
    }

    private Map<String, StockView> stocks(List<String> skus) {
        Map<String, StockView> stocks = new HashMap<>();
        for (String sku : new LinkedHashSet<>(skus)) {
            stockClient.get(sku).ifPresent(s -> stocks.put(sku, s));
        }
        return stocks;
    }

    private static Map<String, Integer> available(Map<String, StockView> stocks) {
        Map<String, Integer> remaining = new HashMap<>();
        stocks.forEach((sku, s) -> remaining.put(sku, s.available()));
        return remaining;
    }

    /** 남은 가용으로 qty 를 담을 수 있으면 차감하고 null, 아니면 경고 문구 */
    private static String reserveWarning(
            Map<String, Integer> remaining, String sku, int qty, String consequence) {
        int left = remaining.getOrDefault(sku, 0);
        if (left >= qty) {
            remaining.put(sku, left - qty);
            return null;
        }
        return "가용 %d개 → %s".formatted(left, consequence);
    }

    private static List<Basis> cleanBasis(List<Basis> basis) {
        if (basis == null) {
            return List.of();
        }
        return basis.stream()
                .filter(b -> b != null && !isBlank(b.source()))
                .distinct()
                .limit(BASIS_MAX)
                .toList();
    }

    private NotProposed tooMany() {
        return NotProposed.of("한 번에 최대 " + properties.maxItems() + "건까지 제안할 수 있습니다. 나눠서 제안해야 합니다.");
    }

    private static String label(OrderStatus status) {
        return STATUS_LABELS.getOrDefault(status, status.name());
    }

    private static String normalizeMemo(String memo) {
        return isBlank(memo) ? null : memo.strip();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
