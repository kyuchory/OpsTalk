package com.opstalk.agent.tools;

import com.opstalk.agent.client.StockClient;
import com.opstalk.agent.client.StockView;
import com.opstalk.agent.readmodel.ReadModelQueries;
import com.opstalk.agent.readmodel.StockShortage;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/** 재고 조회 도구 (docs/08 6장). 반환 값은 JSON 으로 바뀌어 LLM 에 전달됩니다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class StockTools implements AgentTools {

    private final StockClient stockClient;
    private final ReadModelQueries readModel;

    /**
     * get_stock 결과: 원본 재고 + 이 품목을 기다리는 재고 부족 보류 주문.
     *
     * <p>"75개 모두 가용"만 말하면 보류 주문 1,998개가 기다리는 걸 운영자가 놓칩니다. 보류 정보는 readModel 이라 몇 초 늦을 수 있고,
     * readModel 조회가 실패하면 null (재고 답변은 그대로).
     */
    public record StockResult(
            String sku,
            String productName,
            int onHand,
            int reserved,
            int available,
            Instant updatedAt,
            Long stockShortOrders,
            Long stockShortQuantity) {

        static StockResult of(StockView stock, StockShortage shortage) {
            return new StockResult(
                    stock.sku(),
                    stock.productName(),
                    stock.onHand(),
                    stock.reserved(),
                    stock.available(),
                    stock.updatedAt(),
                    shortage == null ? null : shortage.shortOrders(),
                    shortage == null ? null : shortage.shortQuantity());
        }
    }

    @Tool(
            name = "get_stock",
            description =
                    """
                    품목 하나의 현재 재고(실재고 onHand, 예약 reserved, 가용 available)를 원본에서 조회한다.
                    이 품목을 기다리는 재고 부족 보류 주문 건수(stockShortOrders)·수량(stockShortQuantity)도 함께 준다.
                    사용자가 특정 품목 코드를 물을 때, 또는 작업을 제안하기 직전에 사용한다.
                    품목 코드를 모르면 먼저 search_products 로 찾는다.\
                    """)
    public Object getStock(
            @ToolParam(description = "품목 코드, 예: A-100") String sku, ToolContext ctx) {
        return ToolCalls.run(
                ctx,
                "get_stock",
                "재고 조회 중",
                () -> {
                    if (ToolCalls.isBlank(sku)) {
                        return ToolResults.NotFound.of("품목 코드가 비어 있습니다.");
                    }
                    String code = sku.strip();
                    return stockClient
                            .get(code)
                            .<Object>map(s -> StockResult.of(s, shortageOf(code)))
                            .orElseGet(
                                    () ->
                                            ToolResults.NotFound.of(
                                                    "품목 "
                                                            + code
                                                            + " 은(는) 없습니다. search_products 로"
                                                            + " 찾아보세요."));
                });
    }

    /** 보류 정보는 덧붙이는 값이라 실패해도 재고 답변은 돌려줌 */
    private StockShortage shortageOf(String sku) {
        try {
            return readModel.stockShortOf(sku);
        } catch (DataAccessException e) {
            log.warn("보류 주문 조회 실패 sku={} cause={}", sku, e.toString());
            return null;
        }
    }

    @Tool(
            name = "list_stock",
            description =
                    """
                    여러 품목의 재고 현황 목록을 조회한다. 가용 재고가 적은 순서.
                    availableBelow 를 주면 가용 재고가 그보다 적은 품목만 돌려준다.
                    전체 현황, 부족 품목 찾기에 사용한다. 몇 초 늦은 값일 수 있다.\
                    """)
    public Object listStock(
            @ToolParam(required = false, description = "이 값보다 가용 재고가 적은 품목만. 생략하면 전체")
                    Integer availableBelow,
            ToolContext ctx) {
        return ToolCalls.run(
                ctx, "list_stock", "재고 현황 조회 중", () -> readModel.listStock(availableBelow));
    }

    @Tool(
            name = "search_products",
            description =
                    """
                    품목 이름이나 코드 일부로 품목을 찾는다 (예: "바코드 스캐너" → A-100). 최대 20개.
                    사용자가 품목 코드 대신 이름으로 말할 때 사용한다. 여러 개면 사용자에게 어느 것인지 묻는다.\
                    """)
    public Object searchProducts(
            @ToolParam(description = "품목 이름 또는 코드 일부, 예: 스캐너") String keyword, ToolContext ctx) {
        return ToolCalls.run(
                ctx,
                "search_products",
                "품목 검색 중",
                () -> {
                    if (ToolCalls.isBlank(keyword)) {
                        return ToolResults.NotFound.of("검색어가 비어 있습니다.");
                    }
                    List<?> found = stockClient.searchProducts(keyword.strip());
                    return found.isEmpty()
                            ? ToolResults.NotFound.of("'" + keyword.strip() + "' 에 맞는 품목이 없습니다.")
                            : found;
                });
    }
}
