package com.opstalk.common.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Outbox 설정 ({@code opstalk.outbox.*}).
 *
 * <p>이벤트를 발행하는 서비스(주문·재고)만 {@code opstalk.outbox.enabled: true} 로 켭니다. outbox 테이블이 없는 서비스에서 릴레이가 돌지
 * 않게 하기 위해서입니다.
 *
 * <p>릴레이 주기는 {@code opstalk.outbox.poll-interval}(기본 500ms), 정리 시각은 {@code
 * opstalk.outbox.cleanup-cron}(기본 매일 04시)으로 바꿉니다. 둘은 {@code @Scheduled} 가 직접 읽습니다.
 *
 * @param enabled Outbox 기록·발행을 켤지
 * @param batchSize 릴레이가 한 번에 가져오는 미발행 행 수
 * @param sendTimeout Kafka 전송 확인(acks=all)을 기다리는 최대 시간. 넘으면 실패로 기록하고 다음 주기에 다시 보냄
 * @param retention 발행이 끝난 행을 지우기 전까지 보관하는 기간
 * @param maxDrain 배치가 가득 차서 쉬지 않고 이어 보내는 시간의 상한. 스케줄러 스레드를 다른 작업(주문 타임아웃 검사 등)과 나눠 쓰므로 한 주기가 이 시간을
 *     넘으면 멈추고 다음 주기로 넘김
 */
@ConfigurationProperties("opstalk.outbox")
public record OutboxProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("100") int batchSize,
        @DefaultValue("5s") Duration sendTimeout,
        @DefaultValue("7d") Duration retention,
        @DefaultValue("5s") Duration maxDrain) {}
