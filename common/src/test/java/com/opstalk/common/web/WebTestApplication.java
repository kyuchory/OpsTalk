package com.opstalk.common.web;

import jakarta.servlet.Filter;
import jakarta.servlet.ServletException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 공통 웹 처리 검사용 최소 앱. 실제 서비스처럼 자동 설정만으로 붙는지 확인합니다. */
@SpringBootConfiguration
@EnableAutoConfiguration(exclude = DataSourceAutoConfiguration.class) // 웹 처리만 검사
@Import(WebTestApplication.TestController.class)
class WebTestApplication {

    /** 필터에서 난 예외 (컨트롤러 밖) */
    @Bean
    FilterRegistrationBean<Filter> failingFilter() {
        FilterRegistrationBean<Filter> registration =
                new FilterRegistrationBean<>(
                        (req, res, chain) -> {
                            throw new ServletException("필터 실패");
                        });
        registration.addUrlPatterns("/test/filter-failure");
        return registration;
    }

    record CreateRequest(@NotBlank String sku, @Positive int quantity) {}

    static class TestOrderNotFoundException extends BusinessException {
        TestOrderNotFoundException(long orderId) {
            super(
                    ErrorCode.ORDER_NOT_FOUND,
                    "주문 %d을(를) 찾을 수 없습니다.".formatted(orderId),
                    Map.of("orderId", orderId));
        }
    }

    @RestController
    static class TestController {

        private static final Logger log = LoggerFactory.getLogger(TestController.class);

        @GetMapping("/test/orders/{orderId}")
        String order(@PathVariable long orderId) {
            log.info("주문 조회 orderId={}", orderId);
            throw new TestOrderNotFoundException(orderId);
        }

        @PostMapping("/test/orders")
        String create(
                @RequestHeader("Idempotency-Key") String key,
                @Valid @RequestBody CreateRequest request) {
            return "ok";
        }

        @GetMapping("/test/crash")
        String crash() {
            throw new IllegalStateException("내부 정보가 담긴 메시지");
        }

        @GetMapping("/test/operator")
        String operator() {
            return String.valueOf(OperatorContext.current());
        }

        @GetMapping("/test/operator/required")
        String operatorRequired() {
            return String.valueOf(OperatorContext.require());
        }

        /** 이벤트 하나를 보내고 0.3초 뒤 시간 초과되는 SSE (알림·채팅 스트림의 정상 종료와 같은 상황) */
        @GetMapping("/test/sse")
        SseEmitter sse() throws java.io.IOException {
            SseEmitter emitter = new SseEmitter(300L);
            emitter.send(SseEmitter.event().name("hello").data("hi"));
            return emitter;
        }
    }
}
