package com.opstalk.stock.application;

/** 입고 요청 */
public record ReceiveCommand(String sku, int quantity, String memo) {}
