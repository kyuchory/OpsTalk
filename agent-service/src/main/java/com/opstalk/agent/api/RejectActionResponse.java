package com.opstalk.agent.api;

import com.opstalk.agent.action.ActionStatus;

/** POST /agent/actions/{id}/reject 200 응답 {@code { "status": "REJECTED" }} (docs/06 6장) */
public record RejectActionResponse(ActionStatus status) {}
