package com.opstalk.agent.rag;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 정책 문서 원본 (agent_svc.policy_document). 조각은 vector_store 에 있고, 이 표는 재적재·삭제·목록용입니다. */
@Entity
@Table(name = "policy_document")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PolicyDocument {

    @Id
    @Column(name = "doc_id")
    private String docId;

    private String title;

    @Column(name = "content_md")
    private String contentMd;

    @Column(name = "chunk_count")
    private int chunkCount;

    @Column(name = "updated_at")
    private Instant updatedAt;

    static PolicyDocument create(
            String docId, String title, String contentMd, int chunkCount, Instant now) {
        PolicyDocument doc = new PolicyDocument();
        doc.docId = docId;
        doc.replace(title, contentMd, chunkCount, now);
        return doc;
    }

    void replace(String title, String contentMd, int chunkCount, Instant now) {
        this.title = title;
        this.contentMd = contentMd;
        this.chunkCount = chunkCount;
        this.updatedAt = now;
    }
}
