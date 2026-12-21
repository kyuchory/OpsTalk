package com.opstalk.gateway.auth;

/** 로그인한 운영자. 응답 본문({@code GET /api/auth/me})이자 JWT 에 담기는 값 */
public record LoginOperator(long operatorId, String name) {}
