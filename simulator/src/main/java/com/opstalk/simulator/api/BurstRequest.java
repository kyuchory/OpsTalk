package com.opstalk.simulator.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * POST /simulator/bursts (docs/06 7장)
 *
 * @param count 보낼 주문 수 1~500
 * @param skus 무작위로 고를 품목 코드 1~20개 (재고에 없는 코드도 됨 → UNKNOWN_SKU 보류)
 * @param intervalMs 주문 사이 간격 0~10000ms
 */
public record BurstRequest(
        @Min(1) @Max(500) int count,
        @NotEmpty @Size(max = 20) List<@NotBlank @Size(max = 50) String> skus,
        @Min(0) @Max(10_000) int intervalMs) {}
