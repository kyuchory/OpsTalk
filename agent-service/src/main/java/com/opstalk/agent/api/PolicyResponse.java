package com.opstalk.agent.api;

import com.opstalk.agent.rag.PolicyDocument;
import java.time.Instant;

/** 정책 문서. 목록에서는 contentMd 를 빼고(null) 보냅니다 */
public record PolicyResponse(
        String docId, String title, String contentMd, int chunkCount, Instant updatedAt) {

    public static PolicyResponse summary(PolicyDocument d) {
        return new PolicyResponse(
                d.getDocId(), d.getTitle(), null, d.getChunkCount(), d.getUpdatedAt());
    }

    public static PolicyResponse full(PolicyDocument d) {
        return new PolicyResponse(
                d.getDocId(), d.getTitle(), d.getContentMd(), d.getChunkCount(), d.getUpdatedAt());
    }
}
