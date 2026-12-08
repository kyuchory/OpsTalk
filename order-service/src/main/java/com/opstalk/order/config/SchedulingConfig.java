package com.opstalk.order.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 스케줄러 사용 (타임아웃). common outbox 설정에도 있지만 이 서비스가 직접 쓰므로 명시합니다. */
@Configuration
@EnableScheduling
public class SchedulingConfig {}
