package com.uw.copilot.api.dto;

import com.uw.copilot.enrichment.PerilExposure;

import java.util.UUID;

/**
 * Read-only projection of a peril_exposures row, safe to serialize to JSON.
 */
public record PerilExposureDTO(
        UUID id,
        String peril,
        String severity,
        int score,
        String rationale,
        String source,
        boolean isSecondary
) {
    public static PerilExposureDTO from(PerilExposure p) {
        return new PerilExposureDTO(
                p.getId(),
                p.getPeril(),
                p.getSeverity(),
                p.getScore(),
                p.getRationale(),
                p.getSource(),
                p.isSecondary()
        );
    }
}
