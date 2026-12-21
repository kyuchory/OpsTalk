package com.opstalk.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.opstalk.gateway.auth.AuthController;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

/**
 * 로그인과 인증 필터 (docs/06 1.2·2장). 14 완료 기준: 쿠키 없음 401 · 위조 {@code X-Operator-Id} 무시.
 *
 * <p>재고 서비스 대신 받은 헤더를 그대로 돌려주는 가짜 서버를 띄웁니다. Gateway 가 서비스로 무엇을 넘기는지 확인하기 위해서입니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayAuthIntegrationTest {

    static final String PASSWORD = "opstalk1234"; // application.yml 의 시연용 계정
    static final String SECRET = "change-me-to-32-bytes-or-longer-secret";

    /** 가짜 재고 서비스가 마지막으로 받은 요청 헤더 */
    static final AtomicReference<HttpHeadersSnapshot> received = new AtomicReference<>();

    static final DisposableServer stockService =
            HttpServer.create()
                    .port(0)
                    .handle(
                            (req, res) -> {
                                received.set(
                                        new HttpHeadersSnapshot(
                                                req.uri(),
                                                req.requestHeaders().get("X-Operator-Id"),
                                                req.requestHeaders().get("X-Trace-Id"),
                                                req.requestHeaders().get(HttpHeaders.COOKIE)));
                                return res.header("Content-Type", "application/json")
                                        .sendString(Mono.just("{\"sku\":\"A-100\"}"));
                            })
                    .bindNow();

    record HttpHeadersSnapshot(String uri, String operatorId, String traceId, String cookie) {}

    @DynamicPropertySource
    static void routes(DynamicPropertyRegistry registry) {
        registry.add("services.stock-url", () -> "http://localhost:" + stockService.port());
        // 꺼져 있는 서비스: 잠깐 열었다 닫은 포트 (연결 거부)
        registry.add("services.order-url", () -> "http://127.0.0.1:" + closedPort());
    }

    static int closedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @AfterAll
    static void stop() {
        stockService.disposeNow();
    }

    @Autowired WebTestClient web;
    @Autowired ObjectMapper objectMapper;

    @BeforeEach
    void reset() {
        received.set(null);
    }

    // ---- 로그인 ----

    @Test
    void 로그인하면_운영자와_HttpOnly_쿠키를_돌려준다() {
        // when & then
        web.post()
                .uri("/api/auth/login")
                .bodyValue(Map.of("username", "operator1", "password", PASSWORD))
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .value(
                        HttpHeaders.SET_COOKIE,
                        cookie ->
                                assertThat(cookie)
                                        .startsWith("ACCESS_TOKEN=")
                                        .contains("Path=/")
                                        .contains("Max-Age=28800")
                                        .contains("HttpOnly")
                                        .contains("SameSite=Lax"))
                .expectBody()
                .jsonPath("$.operatorId")
                .isEqualTo(1)
                .jsonPath("$.name")
                .isEqualTo("김운영");
    }

    @Test
    void 비밀번호가_틀리면_401_LOGIN_FAILED() {
        // when & then
        web.post()
                .uri("/api/auth/login")
                .bodyValue(Map.of("username", "operator1", "password", "wrong"))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectHeader()
                .doesNotExist(HttpHeaders.SET_COOKIE)
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("LOGIN_FAILED")
                .jsonPath("$.traceId")
                .isNotEmpty();
    }

    @Test
    void 없는_아이디도_같은_LOGIN_FAILED() {
        // when & then: 아이디 존재 여부를 알려 주지 않음
        web.post()
                .uri("/api/auth/login")
                .bodyValue(Map.of("username", "nobody", "password", PASSWORD))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("LOGIN_FAILED");
    }

    @Test
    void 아이디나_비밀번호가_비면_400_VALIDATION_FAILED() {
        // when & then
        web.post()
                .uri("/api/auth/login")
                .bodyValue(Map.of("username", " "))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.details.fields.username")
                .exists()
                .jsonPath("$.details.fields.password")
                .exists();
    }

    @Test
    void 로그인한_쿠키로_내_정보를_조회한다() {
        // given
        String token = login();

        // when & then
        web.get()
                .uri("/api/auth/me")
                .cookie(AuthController.COOKIE, token)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.operatorId")
                .isEqualTo(1)
                .jsonPath("$.name")
                .isEqualTo("김운영");
    }

    @Test
    void 로그아웃하면_쿠키를_만료시킨다() {
        // when & then
        web.post()
                .uri("/api/auth/logout")
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectHeader()
                .value(
                        HttpHeaders.SET_COOKIE,
                        cookie ->
                                assertThat(cookie)
                                        .startsWith("ACCESS_TOKEN=;")
                                        .contains("Max-Age=0"));
    }

    // ---- 인증 필터 (완료 기준) ----

    @Test
    void 쿠키가_없으면_401이고_서비스로_넘기지_않는다() {
        // when & then
        web.get()
                .uri("/api/stocks/A-100")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("UNAUTHENTICATED")
                .jsonPath("$.traceId")
                .isNotEmpty();
        assertThat(received.get()).isNull();

        web.get().uri("/api/auth/me").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void 밖에서_넣은_X_Operator_Id는_무시하고_JWT의_운영자를_넘긴다() {
        // given
        String token = login();

        // when: 다른 운영자(999)인 척
        web.get()
                .uri("/api/stocks/A-100")
                .cookie(AuthController.COOKIE, token)
                .header("X-Operator-Id", "999")
                .exchange()
                .expectStatus()
                .isOk();

        // then: 서비스는 JWT 의 운영자 1 을 받고, 토큰 쿠키는 받지 않음. /api 접두어는 떼어짐
        HttpHeadersSnapshot got = received.get();
        assertThat(got.uri()).isEqualTo("/stocks/A-100");
        assertThat(got.operatorId()).isEqualTo("1");
        assertThat(got.cookie()).isNull();
    }

    @Test
    void 쿠키_없이_X_Operator_Id만_보내도_401() {
        // when & then
        web.get()
                .uri("/api/stocks/A-100")
                .header("X-Operator-Id", "1")
                .exchange()
                .expectStatus()
                .isUnauthorized();
        assertThat(received.get()).isNull();
    }

    @Test
    void 서명이_다르거나_만료된_토큰은_401() {
        // given
        String forged =
                token("another-secret-that-is-32-bytes-long!!", Instant.now().plusSeconds(60));
        String expired = token(SECRET, Instant.now().minusSeconds(1));

        // when & then
        for (String token : new String[] {forged, expired, "not-a-jwt"}) {
            web.get()
                    .uri("/api/stocks/A-100")
                    .cookie(AuthController.COOKIE, token)
                    .exchange()
                    .expectStatus()
                    .isUnauthorized();
        }
        assertThat(received.get()).isNull();
    }

    @Test
    void 로그인과_상태_확인은_쿠키_없이_부를_수_있다() {
        // when & then
        web.get().uri("/api/health").exchange().expectStatus().isOk();
    }

    // ---- traceId ----

    @Test
    void traceId가_없으면_만들어서_서비스와_응답에_같은_값을_싣는다() {
        // given
        String token = login();

        // when
        String responseTraceId =
                web.get()
                        .uri("/api/stocks/A-100")
                        .cookie(AuthController.COOKIE, token)
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .returnResult(String.class)
                        .getResponseHeaders()
                        .getFirst("X-Trace-Id");

        // then
        assertThat(responseTraceId).matches("[0-9a-f]{16}");
        assertThat(received.get().traceId()).isEqualTo(responseTraceId);
    }

    @Test
    void 형식에_맞는_traceId는_이어_쓰고_이상한_값은_바꾼다() {
        // given
        String token = login();

        // when
        call(token, "client-trace-1");
        String kept = received.get().traceId();
        call(token, "bad trace id!");
        String replaced = received.get().traceId();

        // then
        assertThat(kept).isEqualTo("client-trace-1");
        assertThat(replaced).matches("[0-9a-f]{16}");
    }

    // ---- 에러 형식 ----

    @Test
    void 서비스가_꺼져_있으면_503과_공통_에러_형식() {
        // given
        String token = login();

        // when & then
        web.get()
                .uri("/api/orders/1")
                .cookie(AuthController.COOKIE, token)
                .exchange()
                .expectStatus()
                .isEqualTo(503)
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("INTERNAL_ERROR")
                .jsonPath("$.traceId")
                .isNotEmpty();
    }

    @Test
    void 없는_경로는_404_NOT_FOUND() {
        // given
        String token = login();

        // when & then
        web.get()
                .uri("/api/nothing-here")
                .cookie(AuthController.COOKIE, token)
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("NOT_FOUND");
    }

    // ---- 도우미 ----

    private String login() {
        ResponseCookie cookie =
                web.post()
                        .uri("/api/auth/login")
                        .bodyValue(Map.of("username", "operator1", "password", PASSWORD))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .returnResult(JsonNode.class)
                        .getResponseCookies()
                        .getFirst(AuthController.COOKIE);
        assertThat(cookie).isNotNull();
        return cookie.getValue();
    }

    private void call(String token, String traceId) {
        web.get()
                .uri("/api/stocks/A-100")
                .cookie(AuthController.COOKIE, token)
                .header("X-Trace-Id", traceId)
                .exchange()
                .expectStatus()
                .isOk();
    }

    private static String token(String secret, Instant expiresAt) {
        try {
            SignedJWT jwt =
                    new SignedJWT(
                            new JWSHeader(JWSAlgorithm.HS256),
                            new JWTClaimsSet.Builder()
                                    .subject("1")
                                    .claim("name", "김운영")
                                    .expirationTime(Date.from(expiresAt))
                                    .build());
            jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
