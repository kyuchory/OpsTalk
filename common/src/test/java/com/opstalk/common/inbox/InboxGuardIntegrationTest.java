package com.opstalk.common.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opstalk.common.IntegrationTestBase;
import com.opstalk.common.event.EventEnvelope;
import com.opstalk.common.event.EventFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;

/** 04 완료 기준: 같은 이벤트는 한 번만 처리 (docs/12, docs/07 6장). */
class InboxGuardIntegrationTest extends IntegrationTestBase {

    @Autowired InboxGuard inbox;

    @Test
    void 같은_eventId를_두_번_받으면_한_번만_처리된다() {
        // given
        EventEnvelope envelope = EventFixtures.orderCreated(1023L, "A-100", 30);

        // when: Kafka 재전달로 같은 이벤트가 두 번 옴
        boolean first = tx.execute(status -> inbox.tryMarkProcessed(envelope));
        boolean second =
                tx.execute(status -> inbox.tryMarkProcessed(EventFixtures.duplicateOf(envelope)));

        // then
        assertThat(first).isTrue();
        assertThat(second).isFalse();
    }

    @Test
    void 업무_처리가_롤백되면_재전달된_이벤트를_다시_처리한다() {
        // given
        EventEnvelope envelope = EventFixtures.orderCreated(1024L, "A-100", 30);

        // when: 첫 처리는 업무 실패로 롤백
        tx.executeWithoutResult(
                status -> {
                    inbox.tryMarkProcessed(envelope);
                    status.setRollbackOnly();
                });
        boolean retried = tx.execute(status -> inbox.tryMarkProcessed(envelope));

        // then: 기록도 함께 롤백되어 다시 처리됨
        assertThat(retried).isTrue();
    }

    @Test
    void 업무_트랜잭션_없이_부르면_예외가_난다() {
        // given
        EventEnvelope envelope = EventFixtures.orderCreated(1025L, "A-100", 30);

        // when & then: 트랜잭션 밖이면 기록 자체를 거부
        assertThatThrownBy(() -> inbox.tryMarkProcessed(envelope))
                .isInstanceOf(IllegalTransactionStateException.class);
    }
}
