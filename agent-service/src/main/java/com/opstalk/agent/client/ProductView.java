package com.opstalk.agent.client;

/** 품목 검색 결과 (GET /products?q=, docs/06 4장) */
public record ProductView(String sku, String name) {}
