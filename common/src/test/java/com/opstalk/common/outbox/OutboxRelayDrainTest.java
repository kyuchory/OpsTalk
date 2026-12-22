package com.opstalk.common.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** 릴레이가 밀려 있을 때 쉬지 않고 이어 보내는 규칙 (docs/performance.md 5장). 배치 하나의 발행은 OutboxIntegrationTest 가 본다. */
class OutboxRelayDrainTest {

    private static final int BATCH = 100;

    @Test
    void 배치가_가득_차면_쉬지_않고_다음_배치를_보낸다() {
        // given: 100, 100, 30 개가 차례로 나감
        OutboxRelay relay = relay(Duration.ofSeconds(5));
        doReturn(BATCH, BATCH, 30).when(relay).publishBatch();

        // when
        int published = relay.drain();

        // then: 덜 찬 배치(30)에서 멈춤
        assertThat(published).isEqualTo(230);
        verify(relay, times(3)).publishBatch();
    }

    @Test
    void 덜_찬_배치가_나오면_한_번에_멈춘다() {
        // given: 밀린 것이 없음 (또는 전송 실패로 중간에 멈춤)
        OutboxRelay relay = relay(Duration.ofSeconds(5));
        doReturn(40).when(relay).publishBatch();

        // when & then: 예전처럼 한 배치만
        assertThat(relay.drain()).isEqualTo(40);
        verify(relay, times(1)).publishBatch();
    }

    @Test
    void 최대_시간이_지나면_가득_차도_멈춘다() {
        // given: 계속 가득 찬데 상한이 0
        OutboxRelay relay = relay(Duration.ZERO);
        doReturn(BATCH).when(relay).publishBatch();

        // when & then: 한 배치 뒤 다음 주기로 넘김 (스케줄러 스레드를 다른 작업과 나눠 씀)
        assertThat(relay.drain()).isEqualTo(BATCH);
        verify(relay, times(1)).publishBatch();
    }

    private static OutboxRelay relay(Duration maxDrain) {
        OutboxProperties properties =
                new OutboxProperties(
                        true, BATCH, Duration.ofSeconds(5), Duration.ofDays(7), maxDrain);
        return spy(new OutboxRelay(null, null, null, null, properties));
    }
}
