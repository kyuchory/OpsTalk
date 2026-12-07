package com.opstalk.gateway.auth;

import com.opstalk.common.web.BusinessException;
import com.opstalk.common.web.ErrorCode;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** 로그인·로그아웃·내 정보 (docs/06 2장). Gateway 가 직접 처리하고 서비스로 넘기지 않습니다. */
@Slf4j
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    public static final String COOKIE = "ACCESS_TOKEN";

    private final OperatorAccounts accounts;
    private final JwtTokens tokens;
    private final AuthProperties properties;

    @PostMapping("/login")
    public Mono<ResponseEntity<LoginOperator>> login(@RequestBody LoginRequest request) {
        request.validate();
        // BCrypt 비교는 CPU 를 수십 ms 쓰므로 이벤트 루프가 아닌 별도 스레드에서
        return Mono.fromCallable(
                        () -> accounts.authenticate(request.username(), request.password()))
                .subscribeOn(Schedulers.boundedElastic())
                .map(found -> found.orElseThrow(LoginFailedException::new))
                .map(
                        operator -> {
                            log.info("로그인 operatorId={}", operator.operatorId());
                            return ResponseEntity.ok()
                                    .header(
                                            HttpHeaders.SET_COOKIE,
                                            cookie(tokens.issue(operator), tokens.ttl()))
                                    .body(operator);
                        });
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout() {
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO))
                .build();
    }

    /** 인증 필터가 쿠키를 확인한 뒤 넣어 둔 운영자 */
    @GetMapping("/me")
    public LoginOperator me(ServerWebExchange exchange) {
        return AuthenticationWebFilter.operator(exchange);
    }

    private String cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE, value)
                .httpOnly(true)
                .secure(properties.cookieSecure())
                .path("/")
                .sameSite("Lax")
                .maxAge(maxAge)
                .build()
                .toString();
    }

    public record LoginRequest(String username, String password) {

        void validate() {
            Map<String, Object> fields = new LinkedHashMap<>();
            if (username == null || username.isBlank()) {
                fields.put("username", "필수 값입니다.");
            }
            if (password == null || password.isBlank()) {
                fields.put("password", "필수 값입니다.");
            }
            if (!fields.isEmpty()) {
                throw new InvalidLoginRequestException(fields);
            }
        }
    }

    static class InvalidLoginRequestException extends BusinessException {
        InvalidLoginRequestException(Map<String, Object> fields) {
            super(
                    ErrorCode.VALIDATION_FAILED,
                    ErrorCode.VALIDATION_FAILED.defaultMessage(),
                    Map.of("fields", fields));
        }
    }
}
