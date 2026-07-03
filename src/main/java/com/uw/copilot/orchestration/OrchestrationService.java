package com.uw.copilot.orchestration;

import com.uw.copilot.messaging.ResultMessage;
import com.uw.copilot.submission.Submission;

import java.util.UUID;

/**
 * Orchestration state machine — advances submission status based on AI results
 * and external triggers.
 *
 * Implemented by {@link OrchestrationServiceImpl} (Epic F1–F4).
 * The interface is declared separately so ResultListener, DlqListener, and the
 * API controllers can depend on it without a circular compile dependency.
 *
 * All implementations must be {@code @Service} and use {@code @Transactional} internally.
 */
public interface OrchestrationService {

    // ── Inbound result handlers ───────────────────────────────────────────────

    /**
     * Called by ResultListener after a result message is persisted.
     * Determines the next state transition and publishes the next task (if any).
     */
    void handleResult(ResultMessage msg);

    /**
     * Called by DlqListener when a NARRATIVE task exhausts retries.
     * Must substitute a template narrative and advance the submission to DECIDED.
     * Must never set the submission to FAILED_AI.
     * (See CLAUDE.md invariant #4 and docs/HLD.md §8.)
     */
    void applyNarrativeFallback(UUID submissionId, UUID taskId);

    // ── API trigger methods ───────────────────────────────────────────────────

    /**
     * Stepwise: publish an EXTRACT task and advance the submission to PROCESSING.
     * Called by POST /submissions/{id}/extract.
     *
     * @throws IllegalStateException if the submission is not in DRAFT status.
     */
    void startExtraction(UUID submissionId);

    /**
     * Express path: start extraction with expressPath=true so the pipeline
     * auto-skips COPE review (logs REVIEW_SKIPPED) and continues to vision/enrich.
     * Called by POST /submissions/{id}/evaluate.
     * The decision is still AI_PROPOSED; sign-off is still required for export.
     *
     * @throws IllegalStateException if the submission is not in DRAFT status.
     */
    void evaluateExpress(UUID submissionId);

    // ── Watchdog republish ────────────────────────────────────────────────────

    /**
     * Called by the Watchdog for stale in-flight submissions.
     * Re-publishes the pending task appropriate to the current status.
     * Idempotent: extra publishes are safe because ResultListener guards via
     * task_results idempotency.
     */
    void republishPendingTask(Submission sub);

    /**
     * Variant with an explicit origin ("stepwise" for the API trigger endpoints,
     * "watchdog" for the scheduler). The origin only affects audit semantics: a
     * stepwise trigger on an EXTRACTED submission logs REVIEW_COMPLETED (a human
     * reviewed the COPE profile), anything else logs REVIEW_SKIPPED.
     */
    void republishPendingTask(Submission sub, String origin);
}
