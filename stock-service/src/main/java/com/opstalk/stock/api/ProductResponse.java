package com.opstalk.stock.api;

import com.opstalk.stock.domain.Product;

public record ProductResponse(String sku, String name) {

    public static ProductResponse from(Product p) {
        return new ProductResponse(p.getSku(), p.getName());
    }
}
