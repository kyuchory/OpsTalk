package com.opstalk.common.web;

import java.util.List;
import java.util.function.Function;

/**
 * 목록 응답 (docs/06 1.4). 모든 서비스의 목록 API 가 이 모양으로 응답합니다.
 *
 * <pre>{@code { "content": [ ... ], "page": 0, "size": 20, "totalElements": 57 }}</pre>
 *
 * <p>common 이 Spring Data 에 의존하지 않도록 {@code Page} 대신 값을 받습니다. 컨트롤러에서:
 *
 * <pre>{@code
 * Page<ReceiptView> page = queryService.getReceipts(sku, pageNo, size);
 * return PageResponse.of(page.getContent(), page.getNumber(), page.getSize(), page.getTotalElements(),
 *         ReceiptHistoryResponse::from);
 * }</pre>
 */
public record PageResponse<T>(List<T> content, int page, int size, long totalElements) {

    /** 쿼리 기본값·최대값 (docs/06 1.4) */
    public static final int DEFAULT_SIZE = 20;

    public static final int MAX_SIZE = 100;

    public static <S, T> PageResponse<T> of(
            List<S> content, int page, int size, long totalElements, Function<S, T> mapper) {
        return new PageResponse<>(content.stream().map(mapper).toList(), page, size, totalElements);
    }
}
