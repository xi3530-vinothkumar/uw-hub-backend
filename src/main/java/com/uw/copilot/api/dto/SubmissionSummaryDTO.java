package com.uw.copilot.api.dto;

import com.uw.copilot.submission.Decision;
import com.uw.copilot.submission.Submission;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Lightweight projection returned by GET /submissions (list view).
 * Includes the current decision's recommendation and score if available.
 */
public record SubmissionSummaryDTO(
        UUID id,
        String status,
        String recommendation,
        Integer compositeScore,
        OffsetDateTime createdAt,
        boolean expressPath
) {
    /**
     * Builds a summary from a submission with no current decision.
     */
    public static SubmissionSummaryDTO from(Submission sub) {
        return new SubmissionSummaryDTO(
                sub.getId(),
                sub.getStatus().name(),
                null,
                null,
                sub.getCreatedAt(),
                sub.isExpressPath()
        );
    }

    /**
     * Builds a summary from a submission with its current decision.
     */
    public static SubmissionSummaryDTO from(Submission sub, Decision decision) {
        return new SubmissionSummaryDTO(
                sub.getId(),
                sub.getStatus().name(),
                decision != null ? decision.getRecommendation() : null,
                decision != null ? decision.getCompositeScore() : null,
                sub.getCreatedAt(),
                sub.isExpressPath()
        );
    }
}
