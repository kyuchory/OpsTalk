package com.opstalk.agent.rag;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;

/** 임베딩(OpenAI) 호출 실패 → 503 {@code LLM_UNAVAILABLE}. 트랜잭션이 롤백되어 기존 문서·조각은 그대로입니다 */
public class EmbeddingUnavailableException extends BusinessException {

    public EmbeddingUnavailableException() {
        super(ErrorCode.LLM_UNAVAILABLE, "정책 문서 임베딩에 실패했습니다. 잠시 후 다시 시도해 주세요.");
    }
}
