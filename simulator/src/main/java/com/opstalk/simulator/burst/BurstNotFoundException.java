package com.opstalk.simulator.burst;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.util.Map;

public class BurstNotFoundException extends BusinessException {

    public BurstNotFoundException(String burstId) {
        super(
                ErrorCode.NOT_FOUND,
                "시뮬레이션 %s을(를) 찾을 수 없습니다.".formatted(burstId),
                Map.of("burstId", burstId));
    }
}
