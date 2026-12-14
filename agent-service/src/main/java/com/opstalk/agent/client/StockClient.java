package com.opstalk.agent.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.common.idempotency.IdempotencyExecutor;
import com.opstalk.common.web.OperatorContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 재고 서비스 호출 (docs/06 4장). 조회는 도구·제안 검증용, 쓰기(입고)는 확인 카드 실행용(22b)입니다.
 *
 * <p>조회: 없는 대상(404)은 {@link Optional#empty()}. 그 밖의 실패(연결 실패, 5xx)는 {@link RestClientException} 그대로
 * 던지고, 도구가 받아서 LLM 에 "조회 실패"로 알려 줍니다.
 *
 * <p>쓰기: 4xx 거절은 {@link ServiceErrorException}, 연결 실패·타임아웃·5xx 는 {@link RestClientException}.
 */
@Component
public class StockClient {

    private final RestClient http;
    private final RestClient.ResponseSpec.ErrorHandler on4xx;

    public StockClient(@Qualifier("stockRestClient") RestClient http, ObjectMapper objectMapper) {
        this.http = http;
        this.on4xx = ServiceErrorException.on4xx(objectMapper);
    }

    public Optional<StockView> get(String sku) {
        try {
            return Optional.ofNullable(
                    http.get().uri("/stocks/{sku}", sku).retrieve().body(StockView.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    /** 품목 코드 또는 이름 부분 일치, 최대 20개 */
    public List<ProductView> searchProducts(String keyword) {
        List<ProductView> found =
                http.get()
                        .uri(u -> u.path("/products").queryParam("q", keyword).build())
                        .retrieve()
                        .body(new ParameterizedTypeReference<List<ProductView>>() {});
        return found == null ? List.of() : found;
    }

    /** 입고 (201). 같은 키로 다시 보내면 처음 응답을 그대로 받음 */
    public ReceiptResult receive(
            String sku, int quantity, String memo, String idempotencyKey, long operatorId) {
        Map<String, Object> body = new HashMap<>();
        body.put("quantity", quantity);
        body.put("memo", memo);
        ReceiptResult result =
                http.post()
                        .uri("/stocks/{sku}/receipts", sku)
                        .header(IdempotencyExecutor.HEADER, idempotencyKey)
                        .header(OperatorContext.HEADER, String.valueOf(operatorId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body)
                        .retrieve()
                        .onStatus(HttpStatusCode::is4xxClientError, on4xx)
                        .body(ReceiptResult.class);
        if (result == null) {
            throw new RestClientException("재고 서비스 응답 본문 없음: 입고 " + sku);
        }
        return result;
    }
}
