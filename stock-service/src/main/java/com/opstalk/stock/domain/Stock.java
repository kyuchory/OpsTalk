package com.opstalk.stock.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 품목별 재고 (품목당 1행). <b>조회 전용 엔티티</b>입니다.
 *
 * <p>수량 변경은 JPA 변경 감지가 아니라 {@code StockRepository} 의 조건부 UPDATE ... RETURNING 으로만 합니다 (docs/07 4장).
 * 동시에 들어온 예약이 서로의 변경을 덮어쓰지 않게 하기 위해서입니다.
 *
 * <p>{@code version} 은 JPA {@code @Version} 이 아니라 변경마다 SQL 에서 +1 하는 값으로, 이벤트 {@code
 * snapshot.stockVersion} 에 실립니다 (docs/02 7장).
 */
@Entity
@Table(name = "stock")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Stock {

    @Id private String sku;

    private int onHand;

    private int reserved;

    private long version;

    private Instant updatedAt;

    public int getAvailable() {
        return onHand - reserved;
    }
}
