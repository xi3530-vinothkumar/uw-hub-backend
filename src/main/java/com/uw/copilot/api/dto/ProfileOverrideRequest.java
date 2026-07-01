package com.uw.copilot.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for PATCH /api/v1/submissions/{id}/profile.
 */
public record ProfileOverrideRequest(
        @NotBlank(message = "fieldName must not be blank")
        @Size(max = 64, message = "fieldName must not exceed 64 characters")
        String fieldName,

        // value may be blank (underwriter clearing a field), but not null
        String value
) {}
