package com.opstalk.simulator.api;

import com.opstalk.simulator.burst.BurstAccepted;
import com.opstalk.simulator.burst.BurstProgress;
import com.opstalk.simulator.burst.BurstService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 시뮬레이터 (docs/06 7장). 시연용: 외부 채널 주문을 몰아 넣음 */
@RestController
@RequestMapping("/simulator/bursts")
@RequiredArgsConstructor
public class BurstController {

    private final BurstService bursts;

    /** 바로 202 를 주고, 주문은 뒤에서 간격대로 보냄 */
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BurstAccepted start(@Valid @RequestBody BurstRequest request) {
        return bursts.start(request.count(), request.skus(), request.intervalMs());
    }

    @GetMapping("/{burstId}")
    public BurstProgress progress(@PathVariable String burstId) {
        return bursts.progress(burstId);
    }
}
