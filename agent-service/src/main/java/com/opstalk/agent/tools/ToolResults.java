package com.opstalk.agent.tools;

/** 도구가 예외 대신 돌려주는 값 (docs/08 6장). 예외를 던지면 대화가 끊기고, 값으로 주면 LLM 이 사용자에게 설명하거나 되물을 수 있습니다. */
public final class ToolResults {

    private ToolResults() {}

    /** 찾는 대상이 없음. LLM 이 "A-999 는 없습니다. A-100 을 말씀하신 건가요?"처럼 대응 */
    public record NotFound(boolean found, String message) {
        public static NotFound of(String message) {
            return new NotFound(false, message);
        }
    }

    /** 조회 실패 (서비스 연결 실패, 잘못된 입력). LLM 은 숫자를 말하지 않고 확인할 수 없다고 답함 (시스템 프롬프트 1항) */
    public record Failure(String error) {}
}
