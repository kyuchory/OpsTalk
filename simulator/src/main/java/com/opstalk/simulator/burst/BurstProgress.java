package com.opstalk.simulator.burst;

/**
 * 진행 상황 (docs/06 7장). sent = 등록 성공, failed = 등록 실패. sent + failed = requested 이면 끝
 *
 * @param requested 요청한 주문 수
 */
public record BurstProgress(int requested, int sent, int failed) {

    /** 모두 보냈는지 (성공·실패 합계) */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean done() {
        return sent + failed >= requested;
    }
}
