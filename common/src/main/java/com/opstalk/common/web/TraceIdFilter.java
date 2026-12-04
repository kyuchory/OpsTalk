package com.opstalk.common.web;

import com.opstalk.common.trace.TraceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 요청마다 traceId 를 엽니다: {@code X-Trace-Id} 헤더를 이어 쓰거나 새로 만들고, 로그 MDC 와 응답 헤더에 넣습니다.
 *
 * <p>필터 밖으로 나간 예외는 서블릿 컨테이너가 {@code /error} 로 다시 보내는데(error dispatch), 그때도 같은 traceId 를 쓰도록 요청 속성에
 * 남겨 둡니다.
 */
public class TraceIdFilter extends OncePerRequestFilter {

    static final String ATTRIBUTE = TraceIdFilter.class.getName() + ".traceId";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try (var ignored = TraceContext.open(request.getHeader(TraceContext.HEADER))) {
            String traceId = TraceContext.currentTraceId();
            request.setAttribute(ATTRIBUTE, traceId);
            response.setHeader(TraceContext.HEADER, traceId);
            chain.doFilter(request, response);
        }
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterNestedErrorDispatch(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Object traceId = request.getAttribute(ATTRIBUTE);
        try (var ignored = TraceContext.open(traceId instanceof String s ? s : null)) {
            response.setHeader(TraceContext.HEADER, TraceContext.currentTraceId());
            chain.doFilter(request, response);
        }
    }
}
