package com.opstalk.simulator.burst;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;

/** 시작 전 준비(거래처·품목 조회)에 실패 → 502, 주문은 하나도 보내지 않음 */
public class SimulatorDownstreamException extends BusinessException {

    public SimulatorDownstreamException(String message, Throwable cause) {
        super(ErrorCode.DOWNSTREAM_FAILED, message, Map.of(), cause);
    }
}
