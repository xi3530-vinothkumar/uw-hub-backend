package com.uw.copilot.submission;

import java.util.UUID;

/**
 * Submission domain service — manages submission lifecycle transitions.
 * Fully implemented in Epic G (ticket G1+). This interface is declared here in B2
 * so that DlqListener can depend on it for the markFailed path.
 */
public interface SubmissionService {

    /**
     * Marks a submission as failed with the given status and reason.
     * Persists the failure_reason, updates submission status, and bumps last_activity_at.
     *
     * @param submissionId the submission to fail
     * @param failedStatus the terminal failed status (e.g. "FAILED_AI")
     * @param reason       human-readable explanation stored in failure_reason
     */
    void markFailed(UUID submissionId, String failedStatus, String reason);
}
