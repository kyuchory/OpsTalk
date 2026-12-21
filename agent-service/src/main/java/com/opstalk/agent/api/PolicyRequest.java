package com.opstalk.agent.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** PUT /agent/policies/{docId} 본문 (docs/06 6장) */
public record PolicyRequest(
        @NotBlank @Size(max = 200) String title, @NotBlank @Size(max = 20_000) String contentMd) {}
