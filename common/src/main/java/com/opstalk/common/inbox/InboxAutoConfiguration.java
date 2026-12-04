package com.opstalk.common.inbox;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * DB 를 쓰는 서비스에 {@link InboxGuard} 를 등록합니다.
 *
 * <p>호출할 때만 {@code processed_events} 를 쓰므로, 리스너가 없는 서비스에 등록돼도 영향이 없습니다.
 */
@AutoConfiguration(after = JdbcTemplateAutoConfiguration.class)
@ConditionalOnClass(JdbcTemplate.class)
public class InboxAutoConfiguration {

    @Bean
    @ConditionalOnBean(JdbcTemplate.class)
    @ConditionalOnMissingBean
    public InboxGuard inboxGuard(JdbcTemplate jdbcTemplate) {
        return new InboxGuard(jdbcTemplate);
    }
}
