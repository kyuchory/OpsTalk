package com.opstalk.agent.conversation;

/** 메시지 종류 (docs/ddl/agent_svc.sql). 화면에는 USER·ASSISTANT 만 보입니다. */
public enum MessageRole {
    USER,
    ASSISTANT,
    /** 도구 호출 기록 (아직 저장하지 않음, docs/08 8장) */
    TOOL,
    /** 시스템이 대화에 넣는 알림 (후속 제안, 26) */
    SYSTEM_EVENT
}
