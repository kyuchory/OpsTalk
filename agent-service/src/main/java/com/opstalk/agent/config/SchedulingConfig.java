package com.opstalk.agent.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 확인 작업 만료 정리·EXECUTING 잔류 복구 ({@code action/PendingActionScheduler}) */
@Configuration
@EnableScheduling
public class SchedulingConfig {}
