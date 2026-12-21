package com.opstalk.agent.api;

import com.opstalk.agent.readmodel.OrderStatusRow;
import com.opstalk.agent.readmodel.ReadModelQueries;
import com.opstalk.agent.readmodel.StockRow;
import com.opstalk.agent.readmodel.StockShortSummaryRow;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.web.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** readModel 조회 (현황 화면용, docs/06 6장). 에이전트 도구와 같은 쿼리입니다. 값은 몇 초 늦을 수 있습니다. */
@RestController
@RequestMapping("/agent/views")
@RequiredArgsConstructor
public class ViewController {

    private final ReadModelQueries readModel;

    /** 품목별 재고 현황. 가용 적은 순 */
    @GetMapping("/stocks")
    public List<StockRow> stocks(@RequestParam(required = false) Integer availableBelow) {
        return readModel.listStock(availableBelow);
    }

    /** 주문 현황 (목록 응답). 최근 접수 순 */
    @GetMapping("/orders")
    public PageResponse<OrderStatusRow> orders(
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) String sku,
            @RequestParam(required = false) String customer,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(PageResponse.MAX_SIZE) int size) {
        return readModel.searchOrders(status, sku, customer, page, size);
    }

    /** 품목별 보류 주문 수·수량 + 가용재고 */
    @GetMapping("/stock-short-summary")
    public List<StockShortSummaryRow> stockShortSummary() {
        return readModel.summarizeStockShort();
    }
}
