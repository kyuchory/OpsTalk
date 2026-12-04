package com.opstalk.agent.action;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opstalk.agent.chat.ChatStreamSink;
import com.opstalk.agent.chat.FakeChatStreamSink;
import com.opstalk.common.event.EventJson;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** ActionCard 가 docs/06 6장 "확인 카드 JSON" 과 같은 모양인지 검사합니다. */
class ActionCardContractTest {

    private static final ObjectMapper JSON = EventJson.newObjectMapper();

    @Test
    void 확인_카드_JSON_필드는_문서와_같다() throws Exception {
        ActionCard card =
                new ActionCard(
                        UUID.randomUUID(),
                        ActionType.RETRY,
                        "보류 주문 2건을 재처리할까요?",
                        ActionStatus.PROPOSED,
                        Instant.parse("2026-12-03T05:10:11Z"),
                        List.of(
                                ActionItem.waiting(1, "OO상사 · 주문 1023 · A-100 30개", null),
                                ActionItem.waiting(
                                        2, "△△유통 · 주문 1024 · A-100 20개", "가용 50개 중 마지막 20개")),
                        List.of(new Basis("재고 부족 처리 기준", "3. 재처리 우선순위")));

        JsonNode written = JSON.valueToTree(card);
        JsonNode documented = documentedCard();

        assertThat(keys(written)).isEqualTo(keys(documented));
        assertThat(keys(written.get("items").get(0)))
                .isEqualTo(keys(documented.get("items").get(0)));
        assertThat(keys(written.get("basis").get(0)))
                .isEqualTo(keys(documented.get("basis").get(0)));
        assertThat(written.get("expiresAt").asText()).isEqualTo("2026-12-03T05:10:11Z");
    }

    @Test
    void 도구는_ToolContext에서_sink를_꺼내_카드를_내보낸다() {
        FakeChatStreamSink fake = new FakeChatStreamSink();

        ChatStreamSink.from(fake.toolContext()).action(null);

        assertThat(fake.actions).hasSize(1);
    }

    private static TreeSet<String> keys(JsonNode node) {
        TreeSet<String> keys = new TreeSet<>();
        for (Map.Entry<String, JsonNode> field : node.properties()) {
            keys.add(field.getKey());
        }
        return keys;
    }

    private static JsonNode documentedCard() throws Exception {
        Path doc = null;
        for (Path dir = Path.of("").toAbsolutePath();
                dir != null && doc == null;
                dir = dir.getParent()) {
            Path candidate = dir.resolve("docs/06-api-spec.md");
            doc = Files.exists(candidate) ? candidate : null;
        }
        String text = Files.readString(doc);
        String section = text.substring(text.indexOf("#### 확인 카드 JSON"));
        int start = section.indexOf("```json\n") + "```json\n".length();
        return new ObjectMapper()
                .readTree(section.substring(start, section.indexOf("\n```", start)));
    }
}
