package com.uw.copilot.api;

import com.uw.copilot.common.EventLogger;
import com.uw.copilot.submission.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

import static com.uw.copilot.common.EventLogger.DECISION_APPROVED;

/**
 * G3 — Decision approval service.
 *
 * An underwriter calls POST /submissions/{id}/decision/approve to sign off on
 * the AI-proposed decision.  The operation is idempotent: calling it twice on
 * an already-approved decision is a no-op (returns cleanly).
 *
 * Export (POST /submissions/{id}/export) is gated on HUMAN_APPROVED; the
 * ExportService enforces that guard.
 *
 * See: docs/HLD.md §7 and state machine row DECIDED → APPROVED.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApprovalService {

    private final DecisionRepository   decisionRepo;
    private final SubmissionRepository submissionRepo;
    private final EventLogger          eventLogger;

    /**
     * Approve the current decision for a submission.
     *
     * @param submissionId the target submission
     * @param approvedBy   label for the approving actor (e.g. "UW_DEMO" or an underwriter id)
     * @throws IllegalStateException if no current decision exists
     */
    @Transactional
    public void approve(UUID submissionId, String approvedBy) {

        Decision decision = decisionRepo
                .findBySubmissionIdAndIsCurrentTrue(submissionId)
                .orElseThrow(() -> new IllegalStateException(
                        "No current decision exists for submission " + submissionId));

        // Idempotent: already approved — do nothing
        if ("HUMAN_APPROVED".equals(decision.getReviewStatus())) {
            log.debug("ApprovalService: submission {} already HUMAN_APPROVED — idempotent return",
                    submissionId);
            return;
        }

        // Mark the decision as approved
        decision.setReviewStatus("HUMAN_APPROVED");
        decision.setApprovedBy(approvedBy);
        decision.setApprovedAt(OffsetDateTime.now());
        decisionRepo.save(decision);

        // Advance submission to APPROVED
        Submission sub = submissionRepo.findById(submissionId)
                .orElseThrow(() -> new IllegalStateException(
                        "Submission not found: " + submissionId));
        sub.setStatus(SubmissionStatus.APPROVED);
        sub.setLastActivityAt(OffsetDateTime.now());
        submissionRepo.save(sub);

        eventLogger.log(submissionId, null,
                DECISION_APPROVED,
                "SUCCESS",
                "UNDERWRITER",
                Map.of("approvedBy",   approvedBy,
                       "decisionId",   decision.getId().toString(),
                       "score",        String.valueOf(decision.getCompositeScore()),
                       "band",         decision.getRecommendation()));

        log.info("ApprovalService: submission {} APPROVED by {} (decisionId={})",
                submissionId, approvedBy, decision.getId());
    }
}
