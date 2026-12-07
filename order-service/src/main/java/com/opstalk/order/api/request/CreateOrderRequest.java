package com.opstalk.order.api.request;

import com.opstalk.common.event.type.OrderChannel;
import com.opstalk.order.application.CreateOrderCommand;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** POST /orders 요청 (docs/06 3장). 길이 제한은 orders 컬럼 길이와 같음 */
public record CreateOrderRequest(
        @NotNull Long customerId,
        @NotBlank @Size(max = 50) String sku,
        @NotBlank @Size(max = 100) String productName,
        @Positive int quantity,
        @NotNull OrderChannel channel) {

    public CreateOrderCommand toCommand() {
        return new CreateOrderCommand(
                customerId, sku.strip(), productName.strip(), quantity, channel);
    }
}
