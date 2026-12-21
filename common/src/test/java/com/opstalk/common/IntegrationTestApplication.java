package com.opstalk.common;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;

/** Outbox·Inbox 검사용 최소 앱. 실제 서비스처럼 common 자동 설정만으로 붙는지 확인합니다. */
@SpringBootConfiguration
@EnableAutoConfiguration
public class IntegrationTestApplication {}
