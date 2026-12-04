package com.opstalk.stock.application;

import com.opstalk.stock.domain.Product;
import com.opstalk.stock.domain.ProductNotFoundException;
import com.opstalk.stock.domain.StockNumbers;
import com.opstalk.stock.domain.StockReceipt;
import com.opstalk.stock.infra.ProductRepository;
import com.opstalk.stock.infra.StockReceiptRepository;
import com.opstalk.stock.infra.StockRepository;
import java.time.Clock;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class StockCommandService {

    /** 시드처럼 운영자 없이 시스템이 한 입고의 received_by */
    public static final long SYSTEM_OPERATOR_ID = 0L;

    private final StockRepository stockRepository;
    private final ProductRepository productRepository;
    private final StockReceiptRepository receiptRepository;
    private final Clock clock;

    /**
     * 입고: 실재고를 늘리고 입고 이력을 남깁니다.
     *
     * <p>API 에서 부를 때는 {@code IdempotencyExecutor} 가 연 트랜잭션에 참여합니다. 그래서 같은 키로 다시 와도 여기까지 오지 않습니다
     * (docs/07 7장).
     */
    @Transactional
    public ReceiptResult receive(ReceiveCommand command, long operatorId) {
        Product product =
                productRepository
                        .findById(command.sku())
                        .orElseThrow(() -> new ProductNotFoundException(command.sku()));

        StockNumbers numbers =
                stockRepository
                        .receive(command.sku(), command.quantity())
                        .orElseThrow(() -> new ProductNotFoundException(command.sku()));

        StockReceipt receipt =
                receiptRepository.save(
                        StockReceipt.create(
                                command.sku(),
                                command.quantity(),
                                operatorId,
                                command.memo(),
                                clock.instant()));

        // TODO(사람2, feat/09b): 04 머지 후 StockReceived 발행
        //   outbox.append(Topics.STOCK_EVENTS, sku, EventTypes.STOCK_RECEIVED,
        //           new StockReceivedPayload(receiptId, sku, productName, quantity,
        //                   numbers.toSnapshot()), operatorId);

        log.info(
                "입고 sku={} quantity={} receiptId={} onHand={} operatorId={}",
                command.sku(),
                command.quantity(),
                receipt.getReceiptId(),
                numbers.onHand(),
                operatorId);
        return new ReceiptResult(
                receipt.getReceiptId(),
                command.sku(),
                product.getName(),
                command.quantity(),
                numbers);
    }

    /**
     * 초기 재고를 입고 로직으로 넣습니다. 입고 이력이 하나라도 있으면 아무것도 하지 않습니다 (docs/09 6장).
     *
     * @return 시드를 넣었으면 true
     */
    @Transactional
    public boolean seedIfEmpty(Map<String, Integer> quantities) {
        if (receiptRepository.count() > 0) {
            return false;
        }
        quantities.forEach(
                (sku, quantity) ->
                        receive(new ReceiveCommand(sku, quantity, "초기 재고"), SYSTEM_OPERATOR_ID));
        return true;
    }
}
