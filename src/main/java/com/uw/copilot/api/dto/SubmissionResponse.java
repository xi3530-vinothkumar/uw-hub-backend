package com.uw.copilot.api.dto;

import com.uw.copilot.submission.Submission;
import com.uw.copilot.submission.SubmissionStatus;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Full response payload for GET /submissions/{id} and POST /submissions.
 *
 * copeProfile and currentDecision are null for newly-created (DRAFT) submissions
 * that have not yet been processed. events is included when fetched via
 * GET /submissions/{id} and omitted (null) when not requested.
 */
public record SubmissionResponse(
        UUID id,
        String rawText,
        SubmissionStatus status,
        String failureReason,
        OffsetDateTime lastActivityAt,
        boolean expressPath,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        List<CopeProfileDTO> copeProfile,
        DecisionDTO currentDecision,
        List<EventLogDTO> events,
        List<PerilExposureDTO> perilExposures,
        List<PhotoResultDTO> photoResults
) {
    /**
     * Builds from a plain Submission entity with no enriched data.
     * Used on creation where no COPE profile or decision exists yet.
     */
    public static SubmissionResponse from(Submission sub) {
        return new SubmissionResponse(
                sub.getId(),
                sub.getRawText(),
                sub.getStatus(),
                sub.getFailureReason(),
                sub.getLastActivityAt(),
                sub.isExpressPath(),
                sub.getCreatedAt(),
                sub.getUpdatedAt(),
                null,
                null,
                null,
                null,
                null
        );
    }

    /**
     * Builds with full enriched data for the poll endpoint (no peril/photo enrichment).
     */
    public static SubmissionResponse from(
            Submission sub,
            List<CopeProfileDTO> copeProfile,
            DecisionDTO currentDecision,
            List<EventLogDTO> events
    ) {
        return new SubmissionResponse(
                sub.getId(),
                sub.getRawText(),
                sub.getStatus(),
                sub.getFailureReason(),
                sub.getLastActivityAt(),
                sub.isExpressPath(),
                sub.getCreatedAt(),
                sub.getUpdatedAt(),
                copeProfile,
                currentDecision,
                events,
                null,
                null
        );
    }

    /**
     * Builds with full enriched data including peril exposures and photo results.
     * Used by GET /submissions/{id} to return the complete dossier.
     */
    public static SubmissionResponse withEnrichment(
            Submission sub,
            List<CopeProfileDTO> copeProfile,
            DecisionDTO currentDecision,
            List<EventLogDTO> events,
            List<PerilExposureDTO> perilExposures,
            List<PhotoResultDTO> photoResults
    ) {
        return new SubmissionResponse(
                sub.getId(),
                sub.getRawText(),
                sub.getStatus(),
                sub.getFailureReason(),
                sub.getLastActivityAt(),
                sub.isExpressPath(),
                sub.getCreatedAt(),
                sub.getUpdatedAt(),
                copeProfile,
                currentDecision,
                events,
                perilExposures,
                photoResults
        );
    }
}
