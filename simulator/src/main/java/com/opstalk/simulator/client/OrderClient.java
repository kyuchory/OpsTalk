package com.opstalk.simulator.client;

import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** 주문 서비스 (docs/06 3장) */
@Component
public class OrderClient {

    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final RestClient client;

    public OrderClient(@Qualifier("orderRestClient") RestClient client) {
        this.client = client;
    }

    public record Customer(long customerId, String name) {}

    /** 외부 채널 주문 (channel=EXTERNAL 고정: 운영자 헤더 없이 받음) */
    public record CreateOrder(long customerId, String sku, String productName, int quantity) {}

    /** 거래처 전체 (name 없이 부르면 전부) */
    public List<Customer> customers() {
        List<Customer> result =
                client.get()
                        .uri("/customers")
                        .retrieve()
                        .body(new ParameterizedTypeReference<>() {});
        return result == null ? List.of() : result;
    }

    /** 주문 등록 → 202. 실패(4xx·5xx·연결 실패)면 RestClientException */
    public void create(CreateOrder order, String idempotencyKey) {
        client.post()
                .uri("/orders")
                .header(IDEMPOTENCY_KEY, idempotencyKey)
                .body(
                        new Body(
                                order.customerId(),
                                order.sku(),
                                order.productName(),
                                order.quantity(),
                                "EXTERNAL"))
                .retrieve()
                .toBodilessEntity();
    }

    private record Body(
            long customerId, String sku, String productName, int quantity, String channel) {}
}
