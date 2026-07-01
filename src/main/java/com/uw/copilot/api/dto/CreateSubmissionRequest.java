package com.uw.copilot.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for POST /api/v1/submissions.
 * rawText is limited to 50 KB (51 200 bytes ≈ 50 KB) per HLD §6.
 */
public record CreateSubmissionRequest(
        @NotBlank(message = "rawText must not be blank")
        @Size(max = 51_200, message = "rawText must not exceed 50 KB (51200 characters)")
        String rawText
) {}
