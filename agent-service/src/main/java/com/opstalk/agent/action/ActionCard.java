package com.opstalk.agent.action;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 확인 카드 (docs/06 6장 "확인 카드 JSON", frontend/src/api/types.ts 의 ActionCard 와 1:1).
 *
 * <p>필드를 바꾸면 06 문서, types.ts, {@code ActionCardContractTest} 를 함께 고칩니다.
 *
 * @param expiresAt 제안 후 5분. 지나면 확인 시 ACTION_EXPIRED
 * @param basis RAG 근거 (정책 문서 출처). 없으면 빈 목록
 */
public record ActionCard(
        UUID actionId,
        ActionType actionType,
        String preview,
        ActionStatus status,
        Instant expiresAt,
        List<ActionItem> items,
        List<Basis> basis) {}
