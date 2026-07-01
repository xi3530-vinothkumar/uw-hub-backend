package com.uw.copilot.orchestration;

import com.uw.copilot.messaging.ResultMessage;

import java.util.UUID;

/**
 * Orchestration state machine — advances submission status based on AI results.
 * Implemented in Epic F (ticket F1+). This interface is declared here in B2 so
 * that ResultListener and DlqListener can depend on it without a circular compile
 * problem.
 *
 * All implementations must be @Service and may use @Transactional internally.
 */
public interface OrchestrationService {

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
}
