package com.opstalk.agent.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.common.event.type.OrderChannel;
import com.opstalk.common.idempotency.IdempotencyExecutor;
import com.opstalk.common.web.OperatorContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 주문 서비스 호출 (docs/06 3장). 조회는 도구·제안 검증용, 쓰기(등록·재처리·출고·취소)는 확인 카드 실행용(22b)입니다.
 *
 * <p>조회: 없는 대상(404)은 {@link Optional#empty()}, 그 밖의 실패는 {@link RestClientException} 그대로.
 *
 * <p>쓰기: 멱등성 키({@code actionId:itemNo}, docs/07 7.4)와 운영자 ID 를 헤더로 보냅니다. 서비스가 4xx 로 거절하면 {@link
 * ServiceErrorException}, 연결 실패·타임아웃·5xx 는 {@link RestClientException}.
 */
@Component
public class OrderClient {

    private final RestClient http;
    private final RestClient.ResponseSpec.ErrorHandler on4xx;

    public OrderClient(@Qualifier("orderRestClient") RestClient http, ObjectMapper objectMapper) {
        this.http = http;
        this.on4xx = ServiceErrorException.on4xx(objectMapper);
    }

    public Optional<OrderView> get(long orderId) {
        try {
            return Optional.ofNullable(
                    http.get().uri("/orders/{orderId}", orderId).retrieve().body(OrderView.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    /** 여러 주문 원본 (GET /orders?ids=..., 최대 100개). 없는 ID 는 결과에서 빠짐 */
    public List<OrderView> getAll(List<Long> orderIds) {
        if (orderIds.isEmpty()) {
            return List.of();
        }
        String ids = orderIds.stream().map(String::valueOf).collect(Collectors.joining(","));
        OrderPage page =
                http.get()
                        .uri(
                                u ->
                                        u.path("/orders")
                                                .queryParam("ids", ids)
                                                .queryParam("size", orderIds.size())
                                                .build())
                        .retrieve()
                        .body(OrderPage.class);
        return page == null || page.content() == null ? List.of() : page.content();
    }

    /** 목록 응답 (docs/06 1.4) 중 쓰는 부분 */
    private record OrderPage(List<OrderView> content) {}

    /** 거래처 이름 부분 일치 */
    public List<CustomerView> findCustomers(String name) {
        List<CustomerView> found =
                http.get()
                        .uri(u -> u.path("/customers").queryParam("name", name).build())
                        .retrieve()
                        .body(new ParameterizedTypeReference<List<CustomerView>>() {});
        return found == null ? List.of() : found;
    }

    // ---- 쓰기 (확인 카드 실행) ----

    /** 주문 등록 (202, 항상 PENDING). 운영자가 확인한 주문이므로 채널은 MANUAL */
    public OrderCommandResult create(
            long customerId,
            String sku,
            String productName,
            int quantity,
            String idempotencyKey,
            long operatorId) {
        return post(
                "/orders",
                Map.of(
                        "customerId", customerId,
                        "sku", sku,
                        "productName", productName,
                        "quantity", quantity,
                        "channel", OrderChannel.MANUAL),
                idempotencyKey,
                operatorId);
    }

    /** 재처리 STOCK_SHORT → PENDING (202) */
    public OrderCommandResult retry(long orderId, String idempotencyKey, long operatorId) {
        return post("/orders/" + orderId + "/retry", null, idempotencyKey, operatorId);
    }

    /** 출고 CONFIRMED → SHIPPED */
    public OrderCommandResult ship(long orderId, String idempotencyKey, long operatorId) {
        return post("/orders/" + orderId + "/ship", null, idempotencyKey, operatorId);
    }

    /** 취소. 메모는 선택 (서비스 로그에만 남음) */
    public OrderCommandResult cancel(
            long orderId, String memo, String idempotencyKey, long operatorId) {
        Map<String, Object> body = new HashMap<>();
        body.put("memo", memo);
        return post("/orders/" + orderId + "/cancel", body, idempotencyKey, operatorId);
    }

    private OrderCommandResult post(
            String path, Object body, String idempotencyKey, long operatorId) {
        RestClient.RequestBodySpec request =
                http.post()
                        .uri(path)
                        .header(IdempotencyExecutor.HEADER, idempotencyKey)
                        .header(OperatorContext.HEADER, String.valueOf(operatorId));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        OrderCommandResult result =
                request.retrieve()
                        .onStatus(HttpStatusCode::is4xxClientError, on4xx)
                        .body(OrderCommandResult.class);
        if (result == null) {
            throw new RestClientException("주문 서비스 응답 본문 없음: POST " + path);
        }
        return result;
    }
}
