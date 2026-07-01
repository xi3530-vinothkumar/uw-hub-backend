package com.uw.copilot.api.dto;

import com.uw.copilot.submission.CopeProfile;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Read-only projection of a cope_profiles row, safe to serialize to JSON.
 */
public record CopeProfileDTO(
        UUID id,
        String fieldName,
        String value,
        BigDecimal confidence,
        String sourceSnippet,
        boolean overriddenByUser,
        OffsetDateTime updatedAt
) {
    public static CopeProfileDTO from(CopeProfile cp) {
        return new CopeProfileDTO(
                cp.getId(),
                cp.getFieldName(),
                cp.getValue(),
                cp.getConfidence(),
                cp.getSourceSnippet(),
                cp.isOverriddenByUser(),
                cp.getUpdatedAt()
        );
    }
}
