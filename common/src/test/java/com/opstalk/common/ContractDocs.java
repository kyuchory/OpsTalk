package com.opstalk.common;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 계약 문서(docs/04, docs/06)에서 예시 JSON 과 표를 읽어 옵니다. 계약 테스트 전용. */
public final class ContractDocs {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern EVENT_SECTION =
            Pattern.compile(
                    "^### (\\w+)\\s*\\n+```json\\n(.*?)\\n```", Pattern.MULTILINE | Pattern.DOTALL);
    private static final Pattern ERROR_ROW =
            Pattern.compile("^\\| (\\d{3}) \\| (.+?) \\|", Pattern.MULTILINE);
    private static final Pattern CODE = Pattern.compile("`([A-Z_]+)`");

    private ContractDocs() {}

    /** docs/04 4·5장의 이벤트 이름 */
    public static List<String> eventNames() throws IOException {
        List<String> names = new ArrayList<>();
        Matcher m = EVENT_SECTION.matcher(read("04-event-contract.md"));
        while (m.find()) {
            names.add(m.group(1));
        }
        return names;
    }

    /** docs/04 의 "### {eventType}" 바로 아래 예시 JSON */
    public static JsonNode eventExample(String eventType) throws IOException {
        Matcher m = EVENT_SECTION.matcher(read("04-event-contract.md"));
        while (m.find()) {
            if (m.group(1).equals(eventType)) {
                return JSON.readTree(m.group(2));
            }
        }
        throw new IllegalStateException("docs/04 에 " + eventType + " 예시가 없습니다.");
    }

    /** docs/04 2장 봉투 예시 JSON */
    public static JsonNode envelopeExample() throws IOException {
        String doc = read("04-event-contract.md");
        String section = doc.substring(doc.indexOf("## 2. 봉투"));
        int start = section.indexOf("```json\n") + "```json\n".length();
        return JSON.readTree(section.substring(start, section.indexOf("\n```", start)));
    }

    /** docs/06 1.3 표: 에러 코드 → HTTP 상태 */
    public static Map<String, Integer> errorCodes() throws IOException {
        String doc = read("06-api-spec.md");
        String table = doc.substring(doc.indexOf("### 1.3"), doc.indexOf("### 1.4"));
        Map<String, Integer> codes = new LinkedHashMap<>();
        Matcher row = ERROR_ROW.matcher(table);
        while (row.find()) {
            Matcher code = CODE.matcher(row.group(2));
            while (code.find()) {
                codes.put(code.group(1), Integer.parseInt(row.group(1)));
            }
        }
        return codes;
    }

    /** docs/ 아래 파일 (예: "ddl/common-tables.sql") */
    public static String read(String name) throws IOException {
        // gradle 테스트는 모듈 폴더(common/)에서 실행됨 → 위로 올라가며 docs/ 를 찾음
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path doc = dir.resolve("docs").resolve(name);
            if (Files.exists(doc)) {
                return Files.readString(doc);
            }
        }
        throw new IllegalStateException("docs/" + name + " 를 찾을 수 없습니다.");
    }
}
