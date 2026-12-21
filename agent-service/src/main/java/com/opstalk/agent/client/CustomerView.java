package com.opstalk.agent.client;

import com.opstalk.common.event.type.CustomerGrade;

/** 거래처 (GET /customers?name=, docs/06 3장) */
public record CustomerView(long customerId, String name, CustomerGrade grade) {}
