package com.opstalk.agent.rag;

import java.util.ArrayList;
import java.util.List;

/**
 * 마크다운을 {@code ## } 제목 단위로 나눕니다 (docs/08 9.2). 제목은 답변 출처("3. 재처리 우선순위")로 씁니다.
 *
 * <p>각 섹션 본문 앞에 문서 제목과 섹션 제목을 붙입니다. 본문만으로는 무엇에 대한 내용인지 드러나지 않는 짧은 섹션도 검색되게 하기 위함입니다.
 */
final class MarkdownSections {

    /** 첫 {@code ## } 앞의 글(문서 소개)에 붙는 섹션 이름 */
    static final String INTRO = "개요";

    record Section(String heading, String body) {}

    private MarkdownSections() {}

    static List<Section> split(String title, String markdown) {
        List<Section> sections = new ArrayList<>();
        String heading = INTRO;
        StringBuilder body = new StringBuilder();
        boolean inCode = false;
        for (String line : markdown.replace("\r\n", "\n").split("\n")) {
            if (line.startsWith("```")) {
                inCode = !inCode;
            }
            if (!inCode && line.startsWith("## ")) {
                add(sections, title, heading, body);
                heading = line.substring(3).strip();
                body.setLength(0);
            } else if (!inCode && line.startsWith("# ")) {
                continue; // 문서 제목은 각 섹션 앞에 붙이므로 본문에서 뺌
            } else {
                body.append(line).append('\n');
            }
        }
        add(sections, title, heading, body);
        return sections;
    }

    private static void add(
            List<Section> sections, String title, String heading, StringBuilder body) {
        String text = body.toString().strip();
        if (!text.isEmpty()) {
            sections.add(new Section(heading, title + " > " + heading + "\n" + text));
        }
    }

    /** 첫 {@code # } 제목. 없으면 null */
    static String title(String markdown) {
        for (String line : markdown.replace("\r\n", "\n").split("\n")) {
            if (line.startsWith("# ")) {
                return line.substring(2).strip();
            }
        }
        return null;
    }
}
