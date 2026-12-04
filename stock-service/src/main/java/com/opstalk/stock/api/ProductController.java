package com.opstalk.stock.api;

import com.opstalk.stock.application.StockQueryService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 품목 검색 (docs/06 4장). 에이전트가 "스캐너" 같은 말을 sku 로 바꿀 때 씁니다. */
@RestController
@RequestMapping("/products")
@RequiredArgsConstructor
public class ProductController {

    private final StockQueryService stockQueryService;

    @GetMapping
    public List<ProductResponse> search(@RequestParam(required = false) String q) {
        return stockQueryService.searchProducts(q).stream().map(ProductResponse::from).toList();
    }
}
