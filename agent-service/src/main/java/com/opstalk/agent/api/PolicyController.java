package com.opstalk.agent.api;

import com.opstalk.agent.rag.PolicyDocumentRepository;
import com.opstalk.agent.rag.PolicyIngestor;
import com.opstalk.agent.rag.PolicyNotFoundException;
import com.opstalk.common.idempotency.IdempotencyExecutor;
import com.opstalk.common.web.OperatorContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 정책 문서 관리 (docs/06 6장, docs/08 9장). 등록·수정하면 조각을 다시 만들고 임베딩합니다.
 *
 * <p>등록·수정·삭제는 운영자만 (Gateway 를 거친 요청). 정책 문서 내용은 LLM 에 그대로 들어가므로 아무나 올리지 못하게 합니다 (08 10장).
 */
@RestController
@RequestMapping("/agent/policies")
@RequiredArgsConstructor
public class PolicyController {

    /** docId: 소문자·숫자·하이픈, 예: policy-01 */
    static final String DOC_ID = "^[a-z0-9-]{1,50}$";

    private final PolicyDocumentRepository docs;
    private final PolicyIngestor ingestor;
    private final IdempotencyExecutor idempotency;

    /** 목록 (docId 순, 본문 제외) */
    @GetMapping
    public List<PolicyResponse> list() {
        return docs.findAllByOrderByDocIdAsc().stream().map(PolicyResponse::summary).toList();
    }

    /** 문서 하나 (본문 포함, 정책 화면 편집용) */
    @GetMapping("/{docId}")
    public PolicyResponse get(@PathVariable @Pattern(regexp = DOC_ID) String docId) {
        return docs.findById(docId)
                .map(PolicyResponse::full)
                .orElseThrow(() -> new PolicyNotFoundException(docId));
    }

    /** 등록·수정 🔑 — 기존 조각 삭제 후 재적재. 같은 키로 다시 오면 처음 응답 그대로 */
    @PutMapping("/{docId}")
    public ResponseEntity<PolicyResponse> put(
            @PathVariable @Pattern(regexp = DOC_ID) String docId,
            @RequestHeader(value = IdempotencyExecutor.HEADER, required = false) String key,
            @Valid @RequestBody PolicyRequest request,
            HttpServletRequest httpRequest) {
        OperatorContext.require();
        return idempotency.execute(
                key,
                httpRequest,
                Map.of("docId", docId, "request", request),
                PolicyResponse.class,
                () ->
                        ResponseEntity.ok(
                                PolicyResponse.summary(
                                        ingestor.upsert(
                                                docId,
                                                request.title().strip(),
                                                request.contentMd()))));
    }

    /** 문서와 조각 삭제. 없는 문서여도 204 (다시 보내도 같은 결과) */
    @DeleteMapping("/{docId}")
    public ResponseEntity<Void> delete(@PathVariable @Pattern(regexp = DOC_ID) String docId) {
        OperatorContext.require();
        ingestor.delete(docId);
        return ResponseEntity.noContent().build();
    }
}
