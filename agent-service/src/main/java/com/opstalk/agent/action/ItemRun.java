package com.opstalk.agent.action;

/** 실행할 항목 하나. 트랜잭션 밖(2단계)으로 엔티티 대신 넘기는 값 */
public record ItemRun(int itemNo, ItemParams params) {}
