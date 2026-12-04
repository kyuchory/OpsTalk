package com.opstalk.common.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 쓰기 API 멱등성 (docs/07 7장). 같은 키로 다시 오면 업무를 다시 실행하지 않고 처음 응답을 돌려줍니다.
 *
 * <pre>{@code
 * @PostMapping("/orders/{orderId}/ship")
 * public ResponseEntity<OrderResponse> ship(
 *         @PathVariable Long orderId,
 *         @RequestHeader(value = "Idempotency-Key", required = false) String key,
 *         HttpServletRequest request) {
 *     return idempotency.execute(key, request, Map.of("orderId", orderId), OrderResponse.class,
 *             () -> ResponseEntity.ok(OrderResponse.from(orderCommandService.ship(orderId, OperatorContext.current()))));
 * }
 * }</pre>
 *
 * <ul>
 *   <li>멱등성 기록과 업무가 <b>같은 트랜잭션</b>입니다. 업무의 {@code @Transactional} 은 여기서 연 트랜잭션에 참여합니다.
 *   <li>동시에 같은 키가 오면 두 번째 요청은 DB 에서 첫 요청의 커밋을 기다렸다가 저장된 응답을 받습니다 (07 7.2).
 *   <li>2xx 응답만 저장합니다. 업무 예외나 2xx 가 아닌 응답은 전체 롤백되어, 같은 키로 다시 보내면 다시 실행됩니다.
 * </ul>
 */
public class IdempotencyExecutor {

    public static final String HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";
    static final int MAX_KEY_LENGTH = 100;

    /** 처음 요청이 같은 트랜잭션 안에서 처리 중임을 나타내는 자리표시 상태 */
    private static final int IN_PROGRESS = 0;

    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    /** 요청 지문용: 맵 키를 정렬해 Map.of 순서(실행마다 다름)와 무관하게 같은 문자열을 만듦 */
    private final ObjectMapper canonicalMapper;

    private final TransactionTemplate tx;
    private final long lockTimeoutMillis;

    public IdempotencyExecutor(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            TransactionTemplate tx,
            IdempotencyProperties properties) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.canonicalMapper =
                objectMapper.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
        this.tx = tx;
        this.lockTimeoutMillis = properties.lockTimeout().toMillis();
    }

    /**
     * @param key {@code Idempotency-Key} 헤더 값 (없으면 400)
     * @param request 메서드·경로를 기록하고, 같은 키로 다른 API 를 부르는지 검사
     * @param body 요청 내용 (본문 + 경로 변수). 같은 키에 다른 내용이면 422
     * @param responseType 저장된 응답을 되살릴 타입
     * @param business 업무 로직. 이 트랜잭션 안에서 실행
     */
    public <T> ResponseEntity<T> execute(
            String key,
            HttpServletRequest request,
            Object body,
            Class<T> responseType,
            Supplier<ResponseEntity<T>> business) {
        if (key == null || key.isBlank()) {
            throw new IdempotencyKeyRequiredException();
        }
        if (key.length() > MAX_KEY_LENGTH) {
            throw new InvalidIdempotencyKeyException();
        }
        String method = request.getMethod();
        String path = request.getRequestURI();
        String hash = sha256(canonicalJson(body));

        return tx.execute(
                status -> {
                    // 1) 자리표시 INSERT. 다른 트랜잭션이 같은 키를 쓰는 중이면 여기서 그 커밋을 기다림
                    if (!reserve(key, method, path, hash)) {
                        // 2) 이미 처리된 키: 업무를 실행하지 않고 저장된 응답 반환
                        return replay(key, method, path, hash, responseType);
                    }

                    // 3) 처음 보는 키: 업무 실행. 예외가 나면 자리표시까지 전부 롤백
                    ResponseEntity<T> response = business.get();
                    if (!response.getStatusCode().is2xxSuccessful()) {
                        status.setRollbackOnly(); // 2xx 만 저장 (07 7.1)
                        return response;
                    }

                    // 4) 응답 저장
                    jdbc.update(
                            """
                            UPDATE idempotency_record
                               SET response_status = ?, response_body = ?::jsonb
                             WHERE idempotency_key = ?
                            """,
                            response.getStatusCode().value(),
                            toJson(objectMapper, response.getBody()),
                            key);
                    return response;
                });
    }

    /**
     * @return 이 요청이 키를 처음 차지했으면 true
     */
    private boolean reserve(String key, String method, String path, String hash) {
        try {
            // 기다리는 시간을 이 INSERT 에만 제한하고, 업무 로직(주문 FOR UPDATE 등)에는 영향 주지 않음
            jdbc.execute("SET LOCAL lock_timeout = " + lockTimeoutMillis);
            int inserted =
                    jdbc.update(
                            """
                            INSERT INTO idempotency_record
                                (idempotency_key, request_method, request_path, request_hash,
                                 response_status)
                            VALUES (?, ?, ?, ?, ?)
                            ON CONFLICT (idempotency_key) DO NOTHING
                            """,
                            key,
                            method,
                            path,
                            hash,
                            IN_PROGRESS);
            jdbc.execute("SET LOCAL lock_timeout = DEFAULT");
            return inserted == 1;
        } catch (DataAccessException e) {
            if (isLockTimeout(e)) {
                // 첫 요청이 lock-timeout 보다 오래 걸림. 트랜잭션은 이미 실패 상태라 롤백됨
                throw new IdempotencyInProgressException(key);
            }
            throw e;
        }
    }

    /** PostgreSQL lock_not_available (55P03). Spring 기본 변환기는 이 상태를 분류하지 않음 */
    private static boolean isLockTimeout(DataAccessException e) {
        return e instanceof PessimisticLockingFailureException
                || (e.getMostSpecificCause() instanceof SQLException sql
                        && LOCK_NOT_AVAILABLE.equals(sql.getSQLState()));
    }

    private <T> ResponseEntity<T> replay(
            String key, String method, String path, String hash, Class<T> responseType) {
        List<StoredResponse> rows =
                jdbc.query(
                        """
                        SELECT request_method, request_path, request_hash,
                               response_status, response_body::text AS response_body
                          FROM idempotency_record
                         WHERE idempotency_key = ?
                        """,
                        (rs, i) ->
                                new StoredResponse(
                                        rs.getString("request_method"),
                                        rs.getString("request_path"),
                                        rs.getString("request_hash"),
                                        rs.getInt("response_status"),
                                        rs.getString("response_body")),
                        key);
        if (rows.isEmpty()) {
            // INSERT 직후 정리 스케줄러가 지운 극히 드문 경우. 클라이언트가 다시 보내면 처리됨
            throw new IdempotencyInProgressException(key);
        }
        StoredResponse saved = rows.get(0);
        if (!saved.matches(method, path, hash)) {
            throw new IdempotencyKeyReusedException(key);
        }
        if (saved.status() == IN_PROGRESS) {
            // 같은 트랜잭션 안에서 같은 키를 두 번 쓴 경우 (07 7.3: 이론상만 발생)
            throw new IdempotencyInProgressException(key);
        }
        return ResponseEntity.status(saved.status())
                .header(REPLAYED_HEADER, "true")
                .body(fromJson(saved.body(), responseType));
    }

    private String canonicalJson(Object body) {
        // 객체 → 맵·리스트로 바꾼 뒤 정렬된 키로 직렬화 (record 필드 순서·맵 순서와 무관)
        return toJson(canonicalMapper, canonicalMapper.convertValue(body, Object.class));
    }

    private static String toJson(ObjectMapper mapper, Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("멱등성 기록 JSON 변환 실패", e);
        }
    }

    private <T> T fromJson(String json, Class<T> type) {
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("저장된 응답을 읽을 수 없음 type=" + type.getName(), e);
        }
    }

    static String sha256(String value) {
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record StoredResponse(
            String method, String path, String hash, int status, String body) {
        boolean matches(String method, String path, String hash) {
            return this.method.equals(method) && this.path.equals(path) && this.hash.equals(hash);
        }
    }
}
