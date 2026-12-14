package com.opstalk.agent.action;

/**
 * 항목 하나를 실행한 결과 ({@link ActionExecutor} → 결과 기록).
 *
 * @param resultRef 성공 시 결과 ID (ORDER·RETRY·SHIP·CANCEL = 주문 ID, RECEIVE = 입고 ID)
 * @param errorCode 실패 시 서비스의 ErrorCode 이름, 연결 실패·타임아웃·5xx 는 DOWNSTREAM_FAILED
 */
public record ItemResult(
        int itemNo, ItemStatus status, String resultRef, String errorCode, String errorMessage) {

    public static ItemResult done(int itemNo, String resultRef) {
        return new ItemResult(itemNo, ItemStatus.DONE, resultRef, null, null);
    }

    public static ItemResult failed(int itemNo, String errorCode, String errorMessage) {
        return new ItemResult(itemNo, ItemStatus.FAILED, null, errorCode, errorMessage);
    }
}
