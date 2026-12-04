package com.opstalk.stock.api;

import com.opstalk.common.idempotency.IdempotencyExecutor;
import com.opstalk.common.web.OperatorContext;
import com.opstalk.common.web.PageResponse;
import com.opstalk.stock.application.ReceiptView;
import com.opstalk.stock.application.StockCommandService;
import com.opstalk.stock.application.StockQueryService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 재고 API (docs/06 4장) */
@RestController
@RequestMapping("/stocks")
@RequiredArgsConstructor
public class StockController {

    private final StockQueryService stockQueryService;
    private final StockCommandService stockCommandService;
    private final IdempotencyExecutor idempotency;

    @GetMapping("/{sku}")
    public StockResponse get(@PathVariable String sku) {
        return StockResponse.from(stockQueryService.getStock(sku));
    }

    @GetMapping
    public List<StockResponse> getAll(@RequestParam @NotEmpty @Size(max = 100) List<String> skus) {
        return stockQueryService.getStocks(skus).stream().map(StockResponse::from).toList();
    }

    /** 입고 🔑 — 같은 Idempotency-Key 로 다시 오면 저장된 201 응답을 그대로 돌려줌 */
    @PostMapping("/{sku}/receipts")
    public ResponseEntity<ReceiptResponse> receive(
            @PathVariable String sku,
            @RequestHeader(value = IdempotencyExecutor.HEADER, required = false) String key,
            @Valid @RequestBody ReceiveStockRequest request,
            HttpServletRequest httpRequest) {
        long operatorId = OperatorContext.require();
        return idempotency.execute(
                key,
                httpRequest,
                Map.of("sku", sku, "request", request),
                ReceiptResponse.class,
                () ->
                        ResponseEntity.status(HttpStatus.CREATED)
                                .body(
                                        ReceiptResponse.from(
                                                stockCommandService.receive(
                                                        request.toCommand(sku), operatorId))));
    }

    @GetMapping("/{sku}/receipts")
    public PageResponse<ReceiptHistoryResponse> receipts(
            @PathVariable String sku,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(PageResponse.MAX_SIZE) int size) {
        Page<ReceiptView> result = stockQueryService.getReceipts(sku, page, size);
        return PageResponse.of(
                result.getContent(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                ReceiptHistoryResponse::from);
    }
}
