package com.opstalk.gateway.auth;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 로그인 토큰 (HS256 JWT). sub = operatorId, name = 운영자 이름.
 *
 * <p>검증에 실패하면(위조, 만료, 형식 오류) 이유를 구분하지 않고 빈 값을 돌려줍니다. 응답은 모두 401 입니다.
 */
@Component
public class JwtTokens {

    private static final String NAME_CLAIM = "name";

    private final MACSigner signer;
    private final MACVerifier verifier;
    private final Duration ttl;
    private final Clock clock;

    public JwtTokens(AuthProperties properties, Clock clock) {
        byte[] secret = properties.jwt().secret().getBytes(StandardCharsets.UTF_8);
        try {
            this.signer = new MACSigner(secret);
            this.verifier = new MACVerifier(secret);
        } catch (JOSEException e) {
            throw new IllegalStateException("auth.jwt.secret 으로 서명 키를 만들 수 없습니다.", e);
        }
        this.ttl = properties.jwt().ttl();
        this.clock = clock;
    }

    public Duration ttl() {
        return ttl;
    }

    public String issue(LoginOperator operator) {
        Instant now = clock.instant();
        JWTClaimsSet claims =
                new JWTClaimsSet.Builder()
                        .subject(String.valueOf(operator.operatorId()))
                        .claim(NAME_CLAIM, operator.name())
                        .issueTime(Date.from(now))
                        .expirationTime(Date.from(now.plus(ttl)))
                        .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        try {
            jwt.sign(signer);
        } catch (JOSEException e) {
            throw new IllegalStateException("JWT 서명 실패", e);
        }
        return jwt.serialize();
    }

    public Optional<LoginOperator> verify(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            // 알고리즘을 고정: 헤더의 alg 를 믿지 않음 (none·다른 알고리즘으로 바꿔치기 방지)
            if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())
                    || !jwt.verify(verifier)) {
                return Optional.empty();
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Date expiresAt = claims.getExpirationTime();
            if (expiresAt == null || !expiresAt.toInstant().isAfter(clock.instant())) {
                return Optional.empty();
            }
            return Optional.of(
                    new LoginOperator(
                            Long.parseLong(claims.getSubject()),
                            claims.getStringClaim(NAME_CLAIM)));
        } catch (ParseException | JOSEException | NumberFormatException e) {
            return Optional.empty();
        }
    }
}
