package com.opstalk.agent.tools;

import com.opstalk.agent.client.OrderClient;
import com.opstalk.agent.readmodel.OrderStatusRow;
import com.opstalk.agent.readmodel.ReadModelQueries;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.web.PageResponse;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** 주문·거래처 조회 도구 (docs/08 6장) */
@Component
@RequiredArgsConstructor
public class OrderTools implements AgentTools {

    /** search_orders 기본·최대 건수. LLM 에 너무 많이 보내면 토큰만 늘어남 */
    static final int DEFAULT_LIMIT = 20;

    static final int MAX_LIMIT = 50;

    private final OrderClient orderClient;
    private final ReadModelQueries readModel;

    /** search_orders 결과. totalCount 가 orders 보다 많으면 일부만 보여 준 것 */
    public record OrderSearchResult(long totalCount, List<OrderStatusRow> orders) {}

    @Tool(
            name = "get_order",
            description =
                    """
                    주문 하나의 현재 상태와 상세(거래처, 품목, 수량, 보류 사유, 재처리 횟수)를 원본에서 조회한다.
                    사용자가 특정 주문 번호를 물을 때, 또는 작업을 제안하기 직전에 사용한다.\
                    """)
    public Object getOrder(
            @ToolParam(description = "주문 번호, 예: 1023") Long orderId, ToolContext ctx) {
        return ToolCalls.run(
                ctx,
                "get_order",
                "주문 조회 중",
                () -> {
                    if (orderId == null) {
                        return ToolResults.NotFound.of("주문 번호가 비어 있습니다.");
                    }
                    return orderClient
                            .get(orderId)
                            .<Object>map(o -> o)
                            .orElseGet(
                                    () -> ToolResults.NotFound.of("주문 " + orderId + " 은(는) 없습니다."));
                });
    }

    @Tool(
            name = "search_orders",
            description =
                    """
                    조건에 맞는 주문 목록을 최근 접수 순으로 조회한다. 조건은 모두 선택이며 함께 쓰면 모두 만족하는 주문만.
                    totalCount 가 전체 건수이고 orders 는 그중 limit 건. 몇 초 늦은 값일 수 있다.\
                    """)
    public Object searchOrders(
            @ToolParam(
                            required = false,
                            description =
                                    "주문 상태: PENDING(처리 중), CONFIRMED(확정), STOCK_SHORT(재고 부족 보류),"
                                            + " SHIPPED(출고 완료), CANCELLED(취소), TIMEOUT(시간 초과 취소)")
                    String status,
            @ToolParam(required = false, description = "품목 코드나 이름, 예: A-100, 무선 바코드 스캐너")
                    String sku,
            @ToolParam(required = false, description = "거래처 이름 일부, 예: OO상사") String customer,
            @ToolParam(required = false, description = "최대 건수. 기본 20, 최대 50") Integer limit,
            ToolContext ctx) {
        return ToolCalls.run(
                ctx,
                "search_orders",
                "주문 목록 조회 중",
                () -> {
                    OrderStatus parsed = null;
                    if (!ToolCalls.isBlank(status)) {
                        try {
                            parsed = OrderStatus.valueOf(status.strip().toUpperCase(Locale.ROOT));
                        } catch (IllegalArgumentException e) {
                            return new ToolResults.Failure(
                                    "status 는 "
                                            + Arrays.toString(OrderStatus.values())
                                            + " 중 하나여야 합니다.");
                        }
                    }
                    int size =
                            limit == null || limit <= 0
                                    ? DEFAULT_LIMIT
                                    : Math.min(limit, MAX_LIMIT);
                    PageResponse<OrderStatusRow> page =
                            readModel.searchOrders(parsed, sku, customer, 0, size);
                    return new OrderSearchResult(page.totalElements(), page.content());
                });
    }

    @Tool(
            name = "find_stock_short_orders",
            description =
                    """
                    재고 부족으로 보류(STOCK_SHORT)된 주문 목록을 그 품목의 현재 가용 재고(available), 거래처 등급과 함께 조회한다.
                    우선 거래처(PRIORITY) 먼저, 그다음 접수 순서. 재처리 판단에 사용한다. 최대 50건. 몇 초 늦은 값일 수 있다.\
                    """)
    public Object findStockShortOrders(
            @ToolParam(required = false, description = "품목 코드나 이름, 예: A-100. 생략하면 모든 품목")
                    String sku,
            ToolContext ctx) {
        return ToolCalls.run(
                ctx,
                "find_stock_short_orders",
                "보류 주문 조회 중",
                () -> readModel.findStockShortOrders(sku, MAX_LIMIT));
    }

    @Tool(
            name = "summarize_stock_short",
            description =
                    """
                    품목별로 재고 부족 보류 주문 건수(shortOrders)·수량 합계(shortQuantity)와 현재 가용 재고를 요약한다.
                    "보류 몇 건이야?", "어떤 품목이 부족해?" 같은 질문에 사용한다. 몇 초 늦은 값일 수 있다.\
                    """)
    public Object summarizeStockShort(ToolContext ctx) {
        return ToolCalls.run(
                ctx, "summarize_stock_short", "보류 현황 집계 중", readModel::summarizeStockShort);
    }

    @Tool(
            name = "find_customer",
            description =
                    """
                    거래처 이름 일부로 거래처(customerId, 이름, 등급)를 찾는다.
                    여러 개가 나오면 임의로 고르지 말고 사용자에게 어느 거래처인지 확인한다.\
                    """)
    public Object findCustomer(
            @ToolParam(description = "거래처 이름 일부, 예: OO상사") String name, ToolContext ctx) {
        return ToolCalls.run(
                ctx,
                "find_customer",
                "거래처 검색 중",
                () -> {
                    if (ToolCalls.isBlank(name)) {
                        return ToolResults.NotFound.of("거래처 이름이 비어 있습니다.");
                    }
                    List<?> found = orderClient.findCustomers(name.strip());
                    return found.isEmpty()
                            ? ToolResults.NotFound.of("'" + name.strip() + "' 에 맞는 거래처가 없습니다.")
                            : found;
                });
    }
}
