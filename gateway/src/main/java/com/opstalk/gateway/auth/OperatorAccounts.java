package com.opstalk.gateway.auth;

import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** 설정 파일의 운영자 계정으로 아이디·비밀번호를 확인합니다. */
@Component
public class OperatorAccounts {

    /** 없는 아이디일 때도 같은 시간만큼 비교하기 위한 해시 (응답 시간으로 아이디 존재 여부를 알 수 없게) */
    private static final String DUMMY_HASH =
            "{bcrypt}$2a$10$CUS6jC6dZBStGGgG8jgNMOKB1IXE8iolgreFJoFdBLwoD/bUeq52W";

    private final PasswordEncoder encoder =
            PasswordEncoderFactories.createDelegatingPasswordEncoder();
    private final Map<String, AuthProperties.Operator> byUsername;

    public OperatorAccounts(AuthProperties properties) {
        this.byUsername =
                properties.operators().stream()
                        .collect(
                                Collectors.toUnmodifiableMap(
                                        AuthProperties.Operator::username, Function.identity()));
    }

    /** 일치하면 운영자, 아니면 빈 값. BCrypt 비교라 수십 ms 걸리므로 이벤트 루프 밖에서 부릅니다. */
    public Optional<LoginOperator> authenticate(String username, String password) {
        AuthProperties.Operator operator = byUsername.get(username);
        if (operator == null) {
            encoder.matches(password, DUMMY_HASH);
            return Optional.empty();
        }
        if (!encoder.matches(password, operator.passwordHash())) {
            return Optional.empty();
        }
        return Optional.of(new LoginOperator(operator.id(), operator.name()));
    }
}
