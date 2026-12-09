package com.opstalk.simulator.client;

import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** 재고 서비스 (docs/06 4장) */
@Component
public class StockClient {

    private final RestClient client;

    public StockClient(@Qualifier("stockRestClient") RestClient client) {
        this.client = client;
    }

    public record Stock(String sku, String productName) {}

    /** 다건 조회. 없는 sku 는 빠짐 */
    public List<Stock> stocks(List<String> skus) {
        List<Stock> result =
                client.get()
                        .uri(
                                b ->
                                        b.path("/stocks")
                                                .queryParam("skus", String.join(",", skus))
                                                .build())
                        .retrieve()
                        .body(new ParameterizedTypeReference<>() {});
        return result == null ? List.of() : result;
    }
}
