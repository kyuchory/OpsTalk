package com.opstalk.agent.rag;

import com.opstalk.agent.config.PolicyProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 기동 시 정책 문서가 하나도 없으면 시드 문서({@code classpath:policies/*.md})를 적재합니다 (docs/08 9.4).
 *
 * <p>파일 이름 {@code policy-01-stock-short.md} → docId {@code policy-01}, 제목은 첫 {@code # } 줄.
 *
 * <p>한 트랜잭션으로 전부 넣거나 하나도 안 넣습니다. API 키가 없거나 OpenAI 호출이 실패해도 서버는 뜨고, 다음 기동 때 다시 시도합니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class PolicySeeder implements ApplicationRunner {

    private static final String LOCATION = "classpath:policies/*.md";
    private static final Pattern DOC_ID = Pattern.compile("^(policy-\\d+)");

    private final PolicyProperties properties;
    private final PolicyDocumentRepository docs;
    private final PolicyIngestor ingestor;
    private final TransactionTemplate tx;

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.seed() || docs.count() > 0) {
            return;
        }
        try {
            Resource[] files = new PathMatchingResourcePatternResolver().getResources(LOCATION);
            Arrays.sort(files, Comparator.comparing(Resource::getFilename));
            tx.executeWithoutResult(
                    status -> {
                        for (Resource file : files) {
                            seed(file);
                        }
                    });
            log.info("정책 시드 문서 적재 {}개", files.length);
        } catch (IOException | RuntimeException e) {
            log.warn(
                    "정책 시드 문서 적재 실패 (OPENAI_API_KEY 확인). 다음 기동 때 다시 시도합니다. cause={}", e.toString());
        }
    }

    private void seed(Resource file) {
        Matcher id = DOC_ID.matcher(file.getFilename());
        if (!id.find()) {
            throw new IllegalStateException("정책 시드 파일 이름은 policy-NN-... 형식: " + file.getFilename());
        }
        try {
            String content = file.getContentAsString(StandardCharsets.UTF_8);
            String title = MarkdownSections.title(content);
            if (title == null) {
                throw new IllegalStateException("정책 시드 문서에 '# 제목' 이 없음: " + file.getFilename());
            }
            ingestor.upsert(id.group(1), title, content);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
