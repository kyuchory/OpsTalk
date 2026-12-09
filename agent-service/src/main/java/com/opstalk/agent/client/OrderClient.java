package com.opstalk.agent.client;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 주문 서비스 호출 (docs/06 3장). 21 은 조회 메서드, 22a 는 제안 검증용 다건 조회, 쓰기(등록·재처리·출고·취소)는 22b 에서 추가합니다.
 *
 * <p>없는 대상(404)은 {@link Optional#empty()}. 그 밖의 실패는 {@link RestClientException} 그대로 던집니다.
 */
@Component
public class OrderClient {

    private final RestClient http;

    public OrderClient(@Qualifier("orderRestClient") RestClient http) {
        this.http = http;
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
}
