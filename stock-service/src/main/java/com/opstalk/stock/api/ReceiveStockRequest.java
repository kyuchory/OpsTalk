package com.opstalk.stock.api;

import com.opstalk.stock.application.ReceiveCommand;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record ReceiveStockRequest(@Positive int quantity, @Size(max = 200) String memo) {

    public ReceiveCommand toCommand(String sku) {
        return new ReceiveCommand(sku, quantity, memo);
    }
}
