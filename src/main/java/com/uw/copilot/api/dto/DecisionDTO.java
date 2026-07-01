package com.uw.copilot.api.dto;

import com.uw.copilot.submission.Decision;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Read-only projection of the current decisions row including its audit trail.
 */
public record DecisionDTO(
        UUID id,
        int version,
        boolean isCurrent,
        int compositeScore,
        String recommendation,
        String narrative,
        String narrativeSource,
        String pricingGuidance,
        String exposureFlags,
        String reviewStatus,
        String approvedBy,
        OffsetDateTime approvedAt,
        OffsetDateTime createdAt,
        List<AuditEntryResponseDTO> auditEntries
) {
    public static DecisionDTO from(Decision d, List<AuditEntryResponseDTO> auditEntries) {
        return new DecisionDTO(
                d.getId(),
                d.getVersion(),
                d.isCurrent(),
                d.getCompositeScore(),
                d.getRecommendation(),
                d.getNarrative(),
                d.getNarrativeSource(),
                d.getPricingGuidance(),
                d.getExposureFlags(),
                d.getReviewStatus(),
                d.getApprovedBy(),
                d.getApprovedAt(),
                d.getCreatedAt(),
                auditEntries
        );
    }
}
