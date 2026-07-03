package com.uw.copilot.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.uw.copilot.submission.CopeProfile;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Read-only projection of a cope_profiles row, safe to serialize to JSON.
 *
 * The {@code overriddenByUser} field is serialized as {@code overridden} for
 * compatibility with the React frontend's {@code CopeFact} interface.
 */
public record CopeProfileDTO(
        UUID id,
        String fieldName,
        String value,
        BigDecimal confidence,
        String sourceSnippet,
        @JsonProperty("overridden")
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
