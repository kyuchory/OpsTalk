package com.opstalk.order.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import org.junit.jupiter.api.Test;

class ClockConfigTest {

    @Test
    void 시계는_DB_정밀도와_같은_마이크로초_단위로_자른다() {
        // given
        Clock clock = new ClockConfig().clock();

        // when·then: 나노초 자리(마이크로초 미만)가 항상 0
        for (int i = 0; i < 1_000; i++) {
            assertThat(clock.instant().getNano() % 1_000).isZero();
        }
    }
}
