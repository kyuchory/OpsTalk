package com.opstalk.agent.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestClient;

/**
 * 주문·재고 서비스가 4xx 로 거절한 쓰기 요청 (상태 위반, 없는 대상 등). 응답 본문의 {@code code}·{@code message}(docs/06 1.3)를
 * 그대로 담아, 확인 카드 항목의 실패 사유로 보여 줍니다.
 *
 * <p>연결 실패·타임아웃·5xx 는 이 예외가 아니라 {@link org.springframework.web.client.RestClientException} 입니다.
 */
public class ServiceErrorException extends RuntimeException {

    private final int httpStatus;
    private final String code;

    public ServiceErrorException(int httpStatus, String code, String message) {
        super(message);
        this.httpStatus = httpStatus;
        this.code = code;
    }

    public int httpStatus() {
        return httpStatus;
    }

    /** 서비스의 ErrorCode 이름. 본문이 에러 형식이 아니면 {@code HTTP_4xx} */
    public String code() {
        return code;
    }

    /** RestClient 의 4xx 처리기. 본문을 읽어 이 예외로 바꿉니다 */
    static RestClient.ResponseSpec.ErrorHandler on4xx(ObjectMapper objectMapper) {
        return (HttpRequest request, ClientHttpResponse response) -> {
            int status = response.getStatusCode().value();
            String code = "HTTP_" + status;
            String message =
                    request.getMethod() + " " + request.getURI().getPath() + " → " + status;
            try (InputStream body = response.getBody()) {
                JsonNode json = objectMapper.readTree(body);
                if (json != null && json.hasNonNull("code")) {
                    code = json.get("code").asText();
                    if (json.hasNonNull("message")) {
                        message = json.get("message").asText();
                    }
                }
            } catch (IOException e) {
                // 본문이 JSON 이 아님: 상태 코드만으로 실패 처리
            }
            throw new ServiceErrorException(status, code, message);
        };
    }
}
