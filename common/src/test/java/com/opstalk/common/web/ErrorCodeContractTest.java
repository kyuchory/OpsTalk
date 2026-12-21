package com.opstalk.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.opstalk.common.ContractDocs;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** ErrorCode 가 docs/06-api-spec.md 1.3 표와 같은지 검사합니다. */
class ErrorCodeContractTest {

    @Test
    void 에러_코드와_HTTP_상태는_문서_표와_같다() throws Exception {
        Map<String, Integer> inCode =
                Arrays.stream(ErrorCode.values())
                        .collect(Collectors.toMap(Enum::name, ErrorCode::httpStatus));

        assertThat(inCode).isEqualTo(ContractDocs.errorCodes());
    }

    @Test
    void 상세가_없으면_JSON에서_빠진다() {
        assertThat(ErrorResponse.of(ErrorCode.ORDER_NOT_FOUND, "t-1").details()).isNull();
    }
}
