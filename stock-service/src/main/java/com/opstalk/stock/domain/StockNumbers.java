package com.opstalk.stock.domain;

import com.opstalk.common.event.Snapshot;

/** 조건부 UPDATE ... RETURNING 이 돌려주는 변경 직후 수치. */
public record StockNumbers(int onHand, int reserved, long version) {

    public int available() {
        return onHand - reserved;
    }

    /** 이벤트에 싣는 형태 (docs/04 3장) */
    public Snapshot toSnapshot() {
        return Snapshot.of(onHand, reserved, version);
    }
}
