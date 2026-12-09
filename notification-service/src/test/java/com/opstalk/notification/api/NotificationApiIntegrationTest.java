package com.opstalk.notification.api;

import static com.opstalk.common.event.EventFixtures.orderConfirmed;
import static com.opstalk.common.event.EventFixtures.orderShipped;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.opstalk.common.event.EventEnvelope;
import com.opstalk.notification.TestContainers;
import com.opstalk.notification.application.NotificationService;
import com.opstalk.notification.application.NotificationStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 알림 API (docs/06 5장). 실제 HTTP 로 SSE 를 열어 확인합니다. 완료 기준: 재연결 시 누락분 수신 (docs/12 17).
 *
 * <p>Spring 은 SSE 필드를 {@code id:381} 처럼 콜론 뒤 공백 없이 씁니다. 표준상 같은 뜻입니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestContainers.class)
@ActiveProfiles("test")
class NotificationApiIntegrationTest {

    @LocalServerPort int port;
    @Autowired NotificationService notificationService;
    @Autowired NotificationStream notificationStream;
    @Autowired JdbcTemplate jdbc;

    final HttpClient http = HttpClient.newHttpClient();
    SseClient sse;

    @BeforeEach
    void clear() {
        jdbc.update("DELETE FROM notification");
        jdbc.update("DELETE FROM processed_events");
    }

    @AfterEach
    void close() {
        if (sse != null) {
            sse.close();
        }
    }

    @Test
    void 재연결하면_Last_Event_ID_이후_알림을_먼저_받고_이어서_실시간_알림을_받는다() throws Exception {
        // given: 화면이 첫 알림까지 받고 끊긴 사이 두 건이 더 생김
        long seen = save(orderConfirmed(1001, "A-100", 10));
        long missed1 = save(orderConfirmed(1002, "A-100", 20));
        long missed2 = save(orderShipped(1001, "A-100", 10));

        // when: 브라우저가 Last-Event-ID 를 붙여 재연결
        sse = SseClient.open(http, uri("/notifications/stream"), seen);

        // then: 놓친 두 건을 순서대로
        assertThat(sse.nextIds(2)).containsExactly(missed1, missed2);

        // when: 연결된 상태에서 새 알림
        long live = save(orderConfirmed(1003, "A-100", 30));

        // then: 실시간으로 받고, data 는 06 5장 모양
        assertThat(sse.nextIds(1)).containsExactly(live);
        assertThat(sse.lastData())
                .contains("\"id\":" + live)
                .contains("\"level\":\"SUCCESS\"")
                .contains("\"eventType\":\"OrderConfirmed\"")
                .contains("\"orderId\":1003")
                .contains("\"message\":\"OO상사 주문 1003 (A-100 30개) 확정\"")
                .contains("\"createdAt\":\"");
    }

    @Test
    void 처음_연결하면_지난_알림은_다시_보내지_않는다() throws Exception {
        // given: 화면은 목록 API 로 이미 채움 (docs/10 6장)
        save(orderConfirmed(1001, "A-100", 10));

        // when
        sse = SseClient.open(http, uri("/notifications/stream"), null);
        long live = save(orderConfirmed(1002, "A-100", 20));

        // then
        assertThat(sse.nextIds(1)).containsExactly(live);
    }

    @Test
    void 하트비트는_SSE_주석으로_보낸다() throws Exception {
        // given
        sse = SseClient.open(http, uri("/notifications/stream"), null);
        await().atMost(Duration.ofSeconds(5)).until(() -> notificationStream.connectionCount() > 0);

        // when: 25초를 기다리지 않고 직접 호출
        notificationStream.heartbeat();

        // then
        assertThat(sse.nextLineStartingWith(":ping")).isNotNull();
    }

    @Test
    void 서버_종료가_시작되면_열린_SSE_를_닫는다() throws Exception {
        // given
        sse = SseClient.open(http, uri("/notifications/stream"), null);
        await().atMost(Duration.ofSeconds(5)).until(() -> notificationStream.connectionCount() > 0);

        // when: ContextClosedEvent 때 불리는 메서드를 직접 호출
        notificationStream.closeAll();

        // then: 브라우저 쪽 스트림이 끝나고 연결 목록이 비어 graceful shutdown 이 기다리지 않음
        await().atMost(Duration.ofSeconds(5)).until(sse::ended);
        assertThat(notificationStream.connectionCount()).isZero();
    }

    @Test
    void 목록은_afterId_이후_최신_알림을_배열로_준다() throws Exception {
        // given
        long first = save(orderConfirmed(1001, "A-100", 10));
        long second = save(orderConfirmed(1002, "A-100", 20));

        // when
        HttpResponse<String> response = get("/notifications?afterId=" + first);

        // then
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).startsWith("[{\"id\":" + second + ",").endsWith("}]");
    }

    @Test
    void limit이_100을_넘으면_400() throws Exception {
        HttpResponse<String> response = get("/notifications?limit=101");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("VALIDATION_FAILED");
    }

    // ---- 도우미 ----

    private long save(EventEnvelope e) {
        notificationService.handle(e);
        return jdbc.queryForObject(
                "SELECT id FROM notification WHERE event_id = ?", Long.class, e.eventId());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(
                HttpRequest.newBuilder(uri(path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** 줄 단위로 SSE 를 읽어 큐에 쌓는 최소 클라이언트 */
    static final class SseClient {

        private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
        private Stream<String> body;
        private String lastData;
        private volatile boolean ended;

        static SseClient open(HttpClient http, URI uri, Long lastEventId) throws Exception {
            HttpRequest.Builder request =
                    HttpRequest.newBuilder(uri).header("Accept", "text/event-stream").GET();
            if (lastEventId != null) {
                request.header("Last-Event-ID", String.valueOf(lastEventId));
            }
            SseClient client = new SseClient();
            HttpResponse<Stream<String>> response =
                    http.send(request.build(), HttpResponse.BodyHandlers.ofLines());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Type"))
                    .hasValueSatisfying(v -> assertThat(v).startsWith("text/event-stream"));
            client.body = response.body();
            Thread.ofVirtual()
                    .start(
                            () -> {
                                try {
                                    client.body.forEach(client.lines::add);
                                } catch (RuntimeException e) {
                                    // 테스트가 close() 로 끊음
                                }
                                client.ended = true;
                            });
            return client;
        }

        /** 다음 n 개 알림의 id (주석·빈 줄은 건너뜀) */
        List<Long> nextIds(int n) throws InterruptedException {
            List<Long> ids = new java.util.ArrayList<>();
            while (ids.size() < n) {
                String line = poll();
                if (line.startsWith("id:")) {
                    ids.add(Long.parseLong(line.substring(3).trim()));
                } else if (line.startsWith("data:")) {
                    lastData = line.substring(5);
                }
            }
            // id 다음에 오는 event·data 줄까지 읽음
            String line;
            while (!(line = poll()).isEmpty()) {
                if (line.startsWith("data:")) {
                    lastData = line.substring(5);
                }
            }
            return ids;
        }

        String lastData() {
            return lastData;
        }

        String nextLineStartingWith(String prefix) throws InterruptedException {
            String line;
            do {
                line = poll();
            } while (!line.startsWith(prefix));
            return line;
        }

        private String poll() throws InterruptedException {
            String line = lines.poll(10, TimeUnit.SECONDS);
            assertThat(line).as("10초 안에 SSE 줄이 와야 함").isNotNull();
            return line;
        }

        /** 서버가 스트림을 닫았는지 */
        boolean ended() {
            return ended;
        }

        void close() {
            body.close();
        }
    }
}
