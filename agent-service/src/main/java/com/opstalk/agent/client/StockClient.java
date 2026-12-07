package com.opstalk.agent.client;

import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 재고 서비스 호출 (docs/06 4장). 21 은 조회 메서드만, 쓰기(입고)는 22 에서 추가합니다.
 *
 * <p>없는 대상(404)은 {@link Optional#empty()}. 그 밖의 실패(연결 실패, 5xx)는 {@link RestClientException} 그대로
 * 던지고, 도구가 받아서 LLM 에 "조회 실패"로 알려 줍니다.
 */
@Component
public class StockClient {

    private final RestClient http;

    public StockClient(@Qualifier("stockRestClient") RestClient http) {
        this.http = http;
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
}
