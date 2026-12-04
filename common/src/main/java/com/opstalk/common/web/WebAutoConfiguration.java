package com.opstalk.common.web;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.boot.autoconfigure.web.servlet.error.ErrorMvcAutoConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

/**
 * 서블릿 기반 서비스(주문·재고·알림·에이전트·readModel·시뮬레이터)에 공통 웹 처리를 붙입니다.
 *
 * <p>Gateway 는 WebFlux 라 대상이 아닙니다. Gateway 의 traceId·운영자 처리는 14번 브랜치에서 따로 만듭니다.
 */
@AutoConfiguration(before = ErrorMvcAutoConfiguration.class)
@ConditionalOnWebApplication(type = Type.SERVLET)
public class WebAutoConfiguration {

    /** 가장 먼저 실행: 다른 필터의 로그에도 traceId 가 붙도록 */
    @Bean
    public FilterRegistrationBean<TraceIdFilter> traceIdFilter() {
        FilterRegistrationBean<TraceIdFilter> registration =
                new FilterRegistrationBean<>(new TraceIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    @Bean
    public GlobalExceptionHandler globalExceptionHandler() {
        return new GlobalExceptionHandler();
    }

    /** 기본 BasicErrorController 대신 공통 에러 형식 */
    @Bean
    @ConditionalOnMissingBean(ErrorController.class)
    public ErrorResponseController errorResponseController() {
        return new ErrorResponseController();
    }
}
