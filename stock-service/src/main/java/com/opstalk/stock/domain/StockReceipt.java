package com.opstalk.stock.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 입고 이력. on_hand 가 왜 늘었는지 추적하는 근거입니다. */
@Entity
@Table(name = "stock_receipt")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StockReceipt {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long receiptId;

    private String sku;

    private int quantity;

    private Long receivedBy;

    private String memo;

    private Instant receivedAt;

    public static StockReceipt create(
            String sku, int quantity, long receivedBy, String memo, Instant now) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("입고 수량은 1 이상이어야 합니다: " + quantity);
        }
        StockReceipt receipt = new StockReceipt();
        receipt.sku = sku;
        receipt.quantity = quantity;
        receipt.receivedBy = receivedBy;
        receipt.memo = memo;
        receipt.receivedAt = now;
        return receipt;
    }
}
