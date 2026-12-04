package com.opstalk.agent.chat;

/** ToolContext 키 이름 (docs/08 11장). ChatOrchestrator(사람 2)가 넣고, 도구(사람 1·2)가 꺼냅니다. */
public final class ToolContextKeys {

    /** {@link ChatStreamSink} */
    public static final String SINK = "sink";

    /** 대화 ID (UUID) */
    public static final String CONVERSATION_ID = "conversationId";

    /** 요청한 운영자 ID (Long). 확인 작업의 소유자 */
    public static final String OPERATOR_ID = "operatorId";

    /** 요청 traceId (String). 서비스 API 호출 시 X-Trace-Id 로 전달 */
    public static final String TRACE_ID = "traceId";

    private ToolContextKeys() {}
}
