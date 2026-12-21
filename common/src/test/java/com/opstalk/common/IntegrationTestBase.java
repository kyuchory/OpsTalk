package com.opstalk.common;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 실제 PostgreSQL·Kafka 로 Outbox·Inbox 를 검사하는 테스트의 공통 부분 (docs/13 2장). Docker 가 필요합니다.
 *
 * <p>컨테이너는 테스트 클래스 사이에서 재사용합니다. 테이블은 서비스와 같은 docs/ddl/common-tables.sql 로 만듭니다. 테이블을 공유하므로 각 테스트는
 * {@link #newKey()} 로 만든 키로 자기 데이터만 확인합니다.
 */
@SpringBootTest(
        classes = IntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "opstalk.outbox.enabled=true",
            "opstalk.outbox.poll-interval=200ms",
            "opstalk.outbox.send-timeout=5s",
            // Kafka 장애 시 빨리 실패하도록 (기본값이면 최대 60초 대기)
            "spring.kafka.producer.properties.max.block.ms=2000",
            "spring.kafka.producer.properties.request.timeout.ms=1000",
            "spring.kafka.producer.properties.delivery.timeout.ms=2000",
            // common 은 커넥션 풀(HikariCP)을 의존하지 않으므로 단순 DataSource 사용
            "spring.datasource.type=org.springframework.jdbc.datasource.SimpleDriverDataSource"
        })
public abstract class IntegrationTestBase {

    protected static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(
                    DockerImageName.parse("pgvector/pgvector:pg16")
                            .asCompatibleSubstituteFor("postgres"));

    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.0");

    private static boolean schemaCreated;

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", POSTGRES::getDriverClassName);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected TransactionTemplate tx;

    @Autowired
    void createSchemaOnce(JdbcTemplate jdbcTemplate) throws Exception {
        synchronized (IntegrationTestBase.class) {
            if (!schemaCreated) {
                jdbcTemplate.execute(Files.readString(commonTablesSql()));
                schemaCreated = true;
            }
        }
    }

    /** 다른 테스트의 데이터·메시지와 섞이지 않게 테스트마다 새 키를 씁니다. */
    protected static String newKey() {
        return UUID.randomUUID().toString();
    }

    /**
     * 토픽을 처음부터 읽어 키가 같은 메시지를 받은 순서대로 돌려줍니다. {@code expected} 개를 받으면 바로, 아니면 {@code timeout} 뒤에
     * 끝납니다.
     */
    protected static List<ConsumerRecord<String, String>> readMessages(
            String topic, String key, int expected, Duration timeout) {
        Map<String, Object> config =
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        KAFKA.getBootstrapServers(),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        "test-" + UUID.randomUUID(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest",
                        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class,
                        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class);
        List<ConsumerRecord<String, String>> found = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.nanoTime() + timeout.toNanos();
            while (found.size() < expected && System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> record :
                        consumer.poll(Duration.ofMillis(200))) {
                    if (key.equals(record.key())) {
                        found.add(record);
                    }
                }
            }
        }
        return found;
    }

    /** Kafka 를 멈춤. 포트는 그대로라 {@link #resumeKafka()} 후 같은 주소로 다시 연결됩니다. */
    protected static void pauseKafka() {
        DockerClientFactory.instance().client().pauseContainerCmd(KAFKA.getContainerId()).exec();
    }

    protected static void resumeKafka() {
        DockerClientFactory.instance().client().unpauseContainerCmd(KAFKA.getContainerId()).exec();
    }

    private static Path commonTablesSql() {
        // gradle 테스트는 모듈 폴더(common/)에서 실행됨 → 위로 올라가며 docs/ 를 찾음
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path sql = dir.resolve("docs/ddl/common-tables.sql");
            if (Files.exists(sql)) {
                return sql;
            }
        }
        throw new IllegalStateException("docs/ddl/common-tables.sql 을 찾을 수 없습니다.");
    }
}
