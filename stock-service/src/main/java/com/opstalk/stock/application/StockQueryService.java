package com.opstalk.stock.application;

import com.opstalk.stock.domain.Product;
import com.opstalk.stock.domain.ProductNotFoundException;
import com.opstalk.stock.domain.Stock;
import com.opstalk.stock.infra.ProductRepository;
import com.opstalk.stock.infra.StockReceiptRepository;
import com.opstalk.stock.infra.StockRepository;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StockQueryService {

    /** 품목 검색 결과 최대 개수 */
    static final int SEARCH_LIMIT = 20;

    private final StockRepository stockRepository;
    private final ProductRepository productRepository;
    private final StockReceiptRepository receiptRepository;

    public StockView getStock(String sku) {
        Product product =
                productRepository
                        .findById(sku)
                        .orElseThrow(() -> new ProductNotFoundException(sku));
        Stock stock =
                stockRepository.findById(sku).orElseThrow(() -> new ProductNotFoundException(sku));
        return StockView.of(product, stock);
    }

    /** 다건 조회. 없는 sku 는 결과에서 빠집니다. sku 순으로 정렬 */
    public List<StockView> getStocks(Collection<String> skus) {
        Map<String, Product> products =
                productRepository.findAllById(skus).stream()
                        .collect(Collectors.toMap(Product::getSku, Function.identity()));
        return stockRepository.findAllById(products.keySet()).stream()
                .map(stock -> StockView.of(products.get(stock.getSku()), stock))
                .sorted((a, b) -> a.sku().compareTo(b.sku()))
                .toList();
    }

    /** sku 또는 이름 부분 일치. 검색어가 비면 전체(최대 {@value #SEARCH_LIMIT}개) */
    public List<Product> searchProducts(String q) {
        return productRepository.search(
                q == null ? "" : q.strip(), PageRequest.of(0, SEARCH_LIMIT));
    }

    public Page<ReceiptView> getReceipts(String sku, int page, int size) {
        if (!productRepository.existsById(sku)) {
            throw new ProductNotFoundException(sku);
        }
        return receiptRepository
                .findBySkuOrderByReceivedAtDescReceiptIdDesc(sku, PageRequest.of(page, size))
                .map(ReceiptView::from);
    }
}
