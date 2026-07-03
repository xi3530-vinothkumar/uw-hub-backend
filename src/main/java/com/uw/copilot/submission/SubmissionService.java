package com.uw.copilot.submission;

import com.uw.copilot.api.dto.SubmissionResponse;
import com.uw.copilot.common.EventLog;

import java.util.List;
import java.util.UUID;

/**
 * Submission domain service — manages submission lifecycle and exposes
 * operations needed by the API controllers (G1+).
 *
 * The minimal {@link #markFailed} contract is kept for DlqListener compatibility
 * (declared here in B2); the full operation set is added in G1.
 */
public interface SubmissionService {

    // ── Legacy (B2) ──────────────────────────────────────────────────────────

    /**
     * Marks a submission as failed.
     * Called by DlqListener for EXTRACT/VISION DLQ exhaustion.
     *
     * @param submissionId the submission to fail
     * @param failedStatus the terminal failed status string (e.g. "FAILED_AI")
     * @param reason       human-readable explanation stored in failure_reason
     */
    void markFailed(UUID submissionId, String failedStatus, String reason);

    // ── G1 additions ─────────────────────────────────────────────────────────

    /**
     * Creates a new submission in DRAFT status, persists it, and logs
     * SUBMISSION_CREATED.
     *
     * @param rawText the raw submission text (≤ 50 KB)
     * @return the persisted Submission entity
     */
    Submission create(String rawText);

    /**
     * Publishes an EXTRACT task and advances the submission to PROCESSING.
     * Delegates to OrchestrationService.
     *
     * @throws SubmissionNotFoundException if no submission with that id exists
     * @throws IllegalStateException       if the submission is not in DRAFT
     */
    void startExtraction(UUID submissionId);

    /**
     * Express path: starts end-to-end evaluation (skips COPE review step).
     * Delegates to OrchestrationService.
     *
     * @throws SubmissionNotFoundException if no submission with that id exists
     * @throws IllegalStateException       if the submission is not in DRAFT
     */
    void evaluateExpress(UUID submissionId);

    /**
     * Triggers enrichment on the bounded executor.
     * Delegates to OrchestrationService.
     *
     * @throws SubmissionNotFoundException if no submission with that id exists
     */
    void startEnrichment(UUID submissionId);

    /**
     * Runs the rules engine and publishes the NARRATIVE task.
     * Delegates to OrchestrationService.
     *
     * @throws SubmissionNotFoundException if no submission with that id exists
     */
    void startScoring(UUID submissionId);

    /**
     * Returns the full details for a submission: COPE profile, current decision
     * (with audit entries), and event log.
     *
     * @throws SubmissionNotFoundException if no submission with that id exists
     */
    SubmissionResponse getDetails(UUID submissionId);

    /**
     * Returns the append-only event log for a submission ordered by created_at asc.
     *
     * @throws SubmissionNotFoundException if no submission with that id exists
     */
    List<EventLog> getEvents(UUID submissionId);

    /**
     * Returns a lightweight list of all submissions ordered by created_at desc,
     * each with its current decision summary (if any).
     */
    List<com.uw.copilot.api.dto.SubmissionSummaryDTO> listAll();
}
