package com.opstalk.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.opstalk.common.trace.TraceContext;
import java.util.Map;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** 05 완료 기준: 어느 경로로 실패해도 공통 에러 JSON + traceId, 로그에 traceId (docs/12). */
@SpringBootTest(
        classes = WebTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class CommonWebTest {

    @Autowired TestRestTemplate rest;

    /** SSE 시간 초과는 정상 종료: ERROR 로그·스택 트레이스 없이 스트림만 닫힘 */
    @Test
    void SSE_시간_초과는_오류로_남기지_않고_스트림을_닫는다(CapturedOutput output) {
        ResponseEntity<String> res = rest.getForEntity("/test/sse", String.class);

        assertThat(res.getStatusCode().value()).isEqualTo(200);
        assertThat(res.getBody()).contains("event:hello").doesNotContain("SERVICE_UNAVAILABLE");
        assertThat(output)
                .doesNotContain("요청 처리 실패")
                .doesNotContain("AsyncRequestTimeoutException");
    }

    @Test
    void 없는_경로는_NOT_FOUND와_traceId를_돌려준다() {
        ResponseEntity<ErrorResponse> res = rest.getForEntity("/no-such-path", ErrorResponse.class);

        assertThat(res.getStatusCode().value()).isEqualTo(404);
        assertThat(res.getBody().code()).isEqualTo("NOT_FOUND");
        assertThat(res.getBody().message()).isEqualTo(ErrorCode.NOT_FOUND.defaultMessage());
        assertThat(res.getBody().traceId())
                .isNotBlank()
                .isEqualTo(res.getHeaders().getFirst(TraceContext.HEADER));
    }

    @Test
    void 받은_traceId를_응답과_로그에_이어_쓴다(CapturedOutput output) {
        ResponseEntity<ErrorResponse> res =
                get("/test/orders/1023", Map.of("X-Trace-Id", "a1b2c3"));

        assertThat(res.getHeaders().getFirst(TraceContext.HEADER)).isEqualTo("a1b2c3");
        assertThat(res.getBody().traceId()).isEqualTo("a1b2c3");
        assertThat(output).contains("[traceId=a1b2c3]").contains("주문 조회 orderId=1023");
    }

    @Test
    void 업무_예외는_코드_상태_메시지_상세를_그대로_담는다() {
        ResponseEntity<ErrorResponse> res = get("/test/orders/1023", Map.of());

        assertThat(res.getStatusCode().value()).isEqualTo(404);
        assertThat(res.getBody().code()).isEqualTo("ORDER_NOT_FOUND");
        assertThat(res.getBody().message()).isEqualTo("주문 1023을(를) 찾을 수 없습니다.");
        assertThat(res.getBody().details()).containsEntry("orderId", 1023);
    }

    @Test
    void Accept가_SSE여도_에러는_JSON으로_돌려준다() {
        // given: SSE 를 여는 화면은 Accept: text/event-stream 만 보냄 (채팅·알림 스트림)
        HttpHeaders headers = new HttpHeaders();
        headers.setAccept(java.util.List.of(MediaType.TEXT_EVENT_STREAM));

        // when
        ResponseEntity<String> res =
                rest.exchange(
                        "/test/orders/1023",
                        HttpMethod.GET,
                        new HttpEntity<>(headers),
                        String.class);

        // then: 406 이 아니라 원래 에러(404)와 JSON 본문
        assertThat(res.getStatusCode().value()).isEqualTo(404);
        assertThat(res.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(res.getBody()).contains("\"code\":\"ORDER_NOT_FOUND\"");
    }

    @Test
    void 요청_본문_검증_실패는_필드별_사유를_담는다() {
        ResponseEntity<ErrorResponse> res =
                post(
                        "/test/orders",
                        "{\"sku\":\"\",\"quantity\":0}",
                        Map.of("Idempotency-Key", "k-1"));

        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(res.getBody().code()).isEqualTo("VALIDATION_FAILED");
        assertThat(res.getBody().details().get("fields"))
                .asInstanceOf(InstanceOfAssertFactories.MAP)
                .containsOnlyKeys("sku", "quantity");
    }

    @Test
    void 본문을_읽을_수_없으면_VALIDATION_FAILED() {
        ResponseEntity<ErrorResponse> res =
                post("/test/orders", "{not json", Map.of("Idempotency-Key", "k-1"));

        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(res.getBody().code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void Idempotency_Key가_없으면_전용_코드() {
        ResponseEntity<ErrorResponse> res =
                post("/test/orders", "{\"sku\":\"A-100\",\"quantity\":1}", Map.of());

        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(res.getBody().code()).isEqualTo("IDEMPOTENCY_KEY_REQUIRED");
    }

    @Test
    void 경로_값_타입이_다르면_VALIDATION_FAILED() {
        ResponseEntity<ErrorResponse> res = get("/test/orders/abc", Map.of());

        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(res.getBody().code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void 지원하지_않는_메서드는_METHOD_NOT_ALLOWED() {
        ResponseEntity<ErrorResponse> res =
                rest.exchange("/test/crash", HttpMethod.DELETE, null, ErrorResponse.class);

        assertThat(res.getStatusCode().value()).isEqualTo(405);
        assertThat(res.getBody().code()).isEqualTo("METHOD_NOT_ALLOWED");
    }

    @Test
    void 예상하지_못한_예외는_INTERNAL_ERROR이고_내부_메시지를_숨긴다(CapturedOutput output) {
        ResponseEntity<ErrorResponse> res = get("/test/crash", Map.of("X-Trace-Id", "crash-1"));

        assertThat(res.getStatusCode().value()).isEqualTo(500);
        assertThat(res.getBody().code()).isEqualTo("INTERNAL_ERROR");
        assertThat(res.getBody().message()).isEqualTo(ErrorCode.INTERNAL_ERROR.defaultMessage());
        assertThat(output).contains("[traceId=crash-1]").contains("IllegalStateException");
    }

    @Test
    void 필터에서_난_오류도_같은_형식과_traceId로_응답한다() {
        ResponseEntity<ErrorResponse> res =
                get("/test/filter-failure", Map.of("X-Trace-Id", "filter-1"));

        assertThat(res.getStatusCode().value()).isEqualTo(500);
        assertThat(res.getBody().code()).isEqualTo("INTERNAL_ERROR");
        assertThat(res.getBody().traceId()).isEqualTo("filter-1");
        assertThat(res.getHeaders().getFirst(TraceContext.HEADER)).isEqualTo("filter-1");
    }

    @Test
    void 운영자_ID는_헤더에서_읽는다() {
        assertThat(get("/test/operator", Map.of("X-Operator-Id", "7"), String.class).getBody())
                .isEqualTo("7");
        assertThat(get("/test/operator", Map.of(), String.class).getBody()).isEqualTo("null");
    }

    @Test
    void 운영자_ID가_숫자가_아니면_VALIDATION_FAILED() {
        ResponseEntity<ErrorResponse> res = get("/test/operator", Map.of("X-Operator-Id", "abc"));

        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(res.getBody().code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void 운영자가_꼭_필요한데_없으면_UNAUTHENTICATED() {
        ResponseEntity<ErrorResponse> res = get("/test/operator/required", Map.of());

        assertThat(res.getStatusCode().value()).isEqualTo(401);
        assertThat(res.getBody().code()).isEqualTo("UNAUTHENTICATED");
    }

    private ResponseEntity<ErrorResponse> get(String path, Map<String, String> headers) {
        return get(path, headers, ErrorResponse.class);
    }

    private <T> ResponseEntity<T> get(String path, Map<String, String> headers, Class<T> type) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(toHeaders(headers)), type);
    }

    private ResponseEntity<ErrorResponse> post(
            String path, String json, Map<String, String> headers) {
        HttpHeaders h = toHeaders(headers);
        h.setContentType(MediaType.APPLICATION_JSON);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(json, h), ErrorResponse.class);
    }

    private static HttpHeaders toHeaders(Map<String, String> headers) {
        HttpHeaders h = new HttpHeaders();
        headers.forEach(h::add);
        return h;
    }
}
