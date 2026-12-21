package com.opstalk.order.api;

import com.opstalk.common.event.type.OrderChannel;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.idempotency.IdempotencyExecutor;
import com.opstalk.common.web.OperatorContext;
import com.opstalk.common.web.PageResponse;
import com.opstalk.order.api.request.CancelOrderRequest;
import com.opstalk.order.api.request.CreateOrderRequest;
import com.opstalk.order.api.response.OrderAcceptedResponse;
import com.opstalk.order.api.response.OrderCancelResponse;
import com.opstalk.order.api.response.OrderResponse;
import com.opstalk.order.api.response.OrderRetryResponse;
import com.opstalk.order.api.response.OrderShipResponse;
import com.opstalk.order.application.OrderCommandService;
import com.opstalk.order.application.OrderQueryService;
import com.opstalk.order.application.view.OrderView;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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

/** 주문 API (docs/06 3장). 쓰기 API 는 모두 🔑 멱등이며, 출고·취소·재처리는 주문을 잠그고(최대 3초) 처리합니다. */
@RestController
@RequestMapping("/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderQueryService orderQueryService;
    private final OrderCommandService orderCommandService;
    private final IdempotencyExecutor idempotency;

    /**
     * 등록 🔑 — 202. 예약 결과는 재고 서비스가 이벤트로 알려 줍니다. 같은 Idempotency-Key 로 다시 오면 저장된 응답을 그대로 돌려줌
     *
     * <p>운영자 ID 는 Gateway 가 넣는 헤더에서 읽습니다. 수동 등록은 등록자가 필수라 없으면 401, 외부 채널(시뮬레이터 직접 호출)은 null
     * (orders.created_by: EXTERNAL 이면 NULL)
     */
    @PostMapping
    public ResponseEntity<OrderAcceptedResponse> create(
            @RequestHeader(value = IdempotencyExecutor.HEADER, required = false) String key,
            @Valid @RequestBody CreateOrderRequest request,
            HttpServletRequest httpRequest) {
        Long operatorId = operatorOf(request.channel());
        return idempotency.execute(
                key,
                httpRequest,
                request,
                OrderAcceptedResponse.class,
                () ->
                        ResponseEntity.status(HttpStatus.ACCEPTED)
                                .body(
                                        OrderAcceptedResponse.from(
                                                orderCommandService.create(
                                                        request.toCommand(), operatorId))));
    }

    @GetMapping("/{orderId}")
    public OrderResponse get(@PathVariable long orderId) {
        return OrderResponse.from(orderQueryService.getOrder(orderId));
    }

    /** 출고 🔑 — CONFIRMED 에서만. 아니면 409 INVALID_ORDER_STATE, 잠금 대기 초과면 409 ORDER_BUSY */
    @PostMapping("/{orderId}/ship")
    public ResponseEntity<OrderShipResponse> ship(
            @PathVariable long orderId,
            @RequestHeader(value = IdempotencyExecutor.HEADER, required = false) String key,
            HttpServletRequest httpRequest) {
        long operatorId = OperatorContext.require();
        return idempotency.execute(
                key,
                httpRequest,
                Map.of("orderId", orderId),
                OrderShipResponse.class,
                () ->
                        ResponseEntity.ok(
                                OrderShipResponse.from(
                                        orderCommandService.ship(orderId, operatorId))));
    }

    /** 취소 🔑 — 출고 전(PENDING·STOCK_SHORT·CONFIRMED)에서만. 본문(memo)은 선택 */
    @PostMapping("/{orderId}/cancel")
    public ResponseEntity<OrderCancelResponse> cancel(
            @PathVariable long orderId,
            @RequestHeader(value = IdempotencyExecutor.HEADER, required = false) String key,
            @Valid @RequestBody(required = false) CancelOrderRequest request,
            HttpServletRequest httpRequest) {
        long operatorId = OperatorContext.require();
        CancelOrderRequest body = request == null ? CancelOrderRequest.EMPTY : request;
        return idempotency.execute(
                key,
                httpRequest,
                Map.of("orderId", orderId, "request", body),
                OrderCancelResponse.class,
                () ->
                        ResponseEntity.ok(
                                OrderCancelResponse.from(
                                        orderCommandService.cancel(
                                                orderId, body.memo(), operatorId))));
    }

    /** 재처리 🔑 — STOCK_SHORT 에서만. 202: 예약 결과는 이벤트로 나중에 결정 */
    @PostMapping("/{orderId}/retry")
    public ResponseEntity<OrderRetryResponse> retry(
            @PathVariable long orderId,
            @RequestHeader(value = IdempotencyExecutor.HEADER, required = false) String key,
            HttpServletRequest httpRequest) {
        long operatorId = OperatorContext.require();
        return idempotency.execute(
                key,
                httpRequest,
                Map.of("orderId", orderId),
                OrderRetryResponse.class,
                () ->
                        ResponseEntity.status(HttpStatus.ACCEPTED)
                                .body(
                                        OrderRetryResponse.from(
                                                orderCommandService.retry(orderId, operatorId))));
    }

    /** 원본 목록·다건 조회. 조건은 모두 선택이며 함께 주면 AND */
    @GetMapping
    public PageResponse<OrderResponse> search(
            @RequestParam(required = false) @Size(max = PageResponse.MAX_SIZE) List<Long> ids,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) String sku,
            @RequestParam(required = false) Long customerId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(PageResponse.MAX_SIZE) int size) {
        Page<OrderView> result =
                orderQueryService.searchOrders(ids, status, sku, customerId, page, size);
        return PageResponse.of(
                result.getContent(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                OrderResponse::from);
    }

    // 삼항 연산자로 쓰면 require() 의 long 때문에 current() 의 null 이 언박싱되어 NPE 가 나므로 분기로 씀
    private static Long operatorOf(OrderChannel channel) {
        if (channel == OrderChannel.MANUAL) {
            return OperatorContext.require();
        }
        return OperatorContext.current();
    }
}
