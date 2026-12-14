package com.opstalk.agent.api;

import com.opstalk.agent.action.ActionCard;
import com.opstalk.agent.action.ActionResult;
import com.opstalk.agent.action.ActionService;
import com.opstalk.common.idempotency.IdempotencyExecutor;
import com.opstalk.common.web.OperatorContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 확인 카드 조회·확인·거절·실패 재시도 (docs/06 6장). 모두 본인 작업만 (403).
 *
 * <p>쓰기 3개는 🔑. 화면은 {@code confirm:{actionId}} 같은 키를 보냅니다 (docs/07 7.1). 같은 키로 다시 오면 처음 응답 그대로, 다른
 * 키로 두 번째 확인이 오면 409 {@code ACTION_ALREADY_HANDLED}.
 */
@RestController
@RequestMapping("/agent/actions")
@RequiredArgsConstructor
public class ActionController {

    private final ActionService actionService;
    private final IdempotencyExecutor idempotency;

    /** 카드 최신 상태 (새로고침, 실행 결과 다시 보기) */
    @GetMapping("/{actionId}")
    public ActionCard get(@PathVariable UUID actionId) {
        return actionService.get(actionId, OperatorContext.require());
    }

    /** 확인 후 실행 🔑. 결과는 "요청 접수"까지, 확정 여부는 알림 SSE 로 */
    @PostMapping("/{actionId}/confirm")
    public ResponseEntity<ActionResult> confirm(
            @PathVariable UUID actionId,
            @RequestHeader(value = IdempotencyExecutor.HEADER, required = false) String key,
            @RequestBody(required = false) ConfirmActionRequest request,
            HttpServletRequest httpRequest) {
        long operatorId = OperatorContext.require();
        ConfirmActionRequest body = request == null ? ConfirmActionRequest.ALL : request;
        return idempotency.execute(
                key,
                httpRequest,
                Map.of("actionId", actionId, "request", body),
                ActionResult.class,
                () ->
                        ResponseEntity.ok(
                                actionService.confirm(
                                        actionId, operatorId, body.selectedItemNos())));
    }

    /** 거절 🔑 */
    @PostMapping("/{actionId}/reject")
    public ResponseEntity<RejectActionResponse> reject(
            @PathVariable UUID actionId,
            @RequestHeader(value = IdempotencyExecutor.HEADER, required = false) String key,
            HttpServletRequest httpRequest) {
        long operatorId = OperatorContext.require();
        return idempotency.execute(
                key,
                httpRequest,
                Map.of("actionId", actionId),
                RejectActionResponse.class,
                () ->
                        ResponseEntity.ok(
                                new RejectActionResponse(
                                        actionService.reject(actionId, operatorId))));
    }

    /** 실패 항목만 다시 실행 🔑 (PARTIAL·FAILED) → confirm 과 같은 응답 */
    @PostMapping("/{actionId}/retry-failed")
    public ResponseEntity<ActionResult> retryFailed(
            @PathVariable UUID actionId,
            @RequestHeader(value = IdempotencyExecutor.HEADER, required = false) String key,
            HttpServletRequest httpRequest) {
        long operatorId = OperatorContext.require();
        return idempotency.execute(
                key,
                httpRequest,
                Map.of("actionId", actionId),
                ActionResult.class,
                () -> ResponseEntity.ok(actionService.retryFailed(actionId, operatorId)));
    }
}
