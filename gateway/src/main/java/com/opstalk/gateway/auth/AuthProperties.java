package com.opstalk.gateway.auth;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 로그인 설정 (docs/11 6장). 운영자 계정은 설정 파일에 둡니다 (회원 관리는 범위 밖).
 *
 * @param jwt 토큰 서명 키와 유효 기간
 * @param cookieSecure 쿠키 Secure 속성. 로컬(http)은 false, https 배포면 true
 * @param operators 로그인할 수 있는 운영자. 비밀번호는 {@code {bcrypt}...} 해시만 저장
 */
@ConfigurationProperties("auth")
public record AuthProperties(Jwt jwt, boolean cookieSecure, List<Operator> operators) {

    public AuthProperties {
        if (jwt == null) {
            throw new IllegalArgumentException("auth.jwt 설정이 필요합니다.");
        }
        operators = operators == null ? List.of() : List.copyOf(operators);
    }

    /**
     * @param secret HS256 서명 키. 32바이트 이상
     * @param ttl 토큰·쿠키 유효 기간 (기본 8시간)
     */
    public record Jwt(String secret, Duration ttl) {
        public Jwt {
            if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
                throw new IllegalArgumentException("auth.jwt.secret 은 32바이트 이상이어야 합니다.");
            }
            ttl = ttl == null ? Duration.ofHours(8) : ttl;
        }
    }

    public record Operator(long id, String username, String name, String passwordHash) {}
}
