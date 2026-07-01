package com.uw.copilot.orchestration;

import com.uw.copilot.common.EventLogger;
import com.uw.copilot.messaging.ResultMessage;
import com.uw.copilot.messaging.TaskPublisher;
import com.uw.copilot.submission.CopeProfile;
import com.uw.copilot.submission.CopeProfileRepository;
import com.uw.copilot.submission.Decision;
import com.uw.copilot.submission.DecisionRepository;
import com.uw.copilot.submission.PhotoRepository;
import com.uw.copilot.submission.Submission;
import com.uw.copilot.submission.SubmissionRepository;
import com.uw.copilot.submission.SubmissionStatus;
import com.uw.copilot.submission.TaskResultRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Concrete implementation of the orchestration state machine.
 *
 * C1 scope: handles EXTRACT results — persists COPE profile rows and advances the
 * submission to EXTRACTED, plus the narrative fallback path from DlqListener.
 *
 * Stubs for VISION and NARRATIVE handling, and the downstream "publish extract /
 * enrich + score" steps, are marked with a TODO/ticket label and throw
 * UnsupportedOperationException so callers fail loudly until those tickets land.
 *
 * Invariants enforced here:
 *  - The domain write (COPE rows) and status update run inside one @Transactional.
 *    The task_results idempotency row is written by ResultListener in the same
 *    outer transaction before this method is called.
 *  - lastActivityAt is bumped on every successful state transition (done by
 *    Submission.onUpdate() via @PreUpdate once save() is called).
 *  - Narrative failure NEVER produces FAILED_AI (applyNarrativeFallback).
 *  - All state changes are recorded in event_logs via EventLogger.
 *
 * See docs/HLD.md §9 (state machine table) and docs/LLD.md §4.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrchestrationServiceImpl implements OrchestrationService {

    // --- COPE field names the extraction handler is expected to return ---
    // Kept as a constant list so the upsert loop is explicit and testable.
    private static final List<String> KNOWN_COPE_FIELDS = List.of(
            "construction_type",
            "year_built",
            "roof_age",
            "occupancy_type",
            "sprinklers",
            "alarm_type",
            "address",
            "total_insured_value",
            "stories",
            "square_footage",
            "building_age",
            "roof_type",
            "basement",
            "heating_type",
            "security_measures"
    );

    private final SubmissionRepository submissionRepo;
    private final CopeProfileRepository copeProfileRepo;
    private final TaskPublisher taskPublisher;
    private final EventLogger eventLogger;
    private final PhotoRepository photoRepo;
    private final DecisionRepository decisionRepo;
    private final TaskResultRepository taskResultRepo;

    // -------------------------------------------------------------------------
    // Entry-point — dispatches by taskType
    // -------------------------------------------------------------------------

    @Override
    public void handleResult(ResultMessage msg) {
        Submission sub = submissionRepo.findById(msg.getSubmissionId())
                .orElseThrow(() -> new IllegalStateException(
                        "Submission not found: " + msg.getSubmissionId()));

        switch (msg.getTaskType().toUpperCase()) {
            case "EXTRACT"    -> handleExtractionResult(sub, msg);
            case "VISION"     -> handleVisionResult(sub, msg);
            case "NARRATIVE"  -> handleNarrativeResult(sub, msg);
            default -> {
                log.warn("OrchestrationServiceImpl: unknown taskType={} for submission={}",
                        msg.getTaskType(), msg.getSubmissionId());
                eventLogger.log(msg.getSubmissionId(), msg.getTaskId(),
                        "UNKNOWN_TASK_TYPE", "FAILURE", "SYSTEM",
                        Map.of("taskType", msg.getTaskType()));
            }
        }
    }

    // -------------------------------------------------------------------------
    // EXTRACT result — C1 ticket scope
    // -------------------------------------------------------------------------

    /**
     * Persists COPE profile rows extracted by the AI worker and advances the
     * submission to EXTRACTED.
     *
     * The outer transaction is opened by ResultListener; this method runs inside
     * it. If anything throws the whole transaction rolls back, the ack is not
     * sent, and RabbitMQ redelivers.
     *
     * Payload contract (from Python ai-worker):
     * {
     *   "construction_type": "...",
     *   "year_built": "...",
     *   ...                          (any COPE field)
     *   "confidences": { "<field>": 0.95, ... },
     *   "source_snippets": { "<field>": "...snippet...", ... }
     * }
     */
    @Transactional
    void handleExtractionResult(Submission sub, ResultMessage msg) {
        if ("FAILURE".equalsIgnoreCase(msg.getStatus())) {
            log.warn("OrchestrationServiceImpl: EXTRACT FAILURE submissionId={} reason={}",
                    sub.getId(), msg.getErrorMessage());
            markFailed(sub.getId(), msg.getTaskId(), SubmissionStatus.FAILED_AI,
                    "Extract failed: " + msg.getErrorMessage());
            return;
        }

        Map<String, Object> payload = msg.getPayload();
        if (payload == null) {
            log.warn("OrchestrationServiceImpl: EXTRACT SUCCESS but null payload submissionId={}",
                    sub.getId());
            markFailed(sub.getId(), msg.getTaskId(), SubmissionStatus.FAILED_AI,
                    "Extract returned null payload");
            return;
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> confidences = (Map<String, Object>)
                payload.getOrDefault("confidences", Map.of());

        @SuppressWarnings("unchecked")
        Map<String, Object> snippets = (Map<String, Object>)
                payload.getOrDefault("source_snippets", Map.of());

        int savedCount = 0;

        // Upsert every field that appears in the payload (not just the known list,
        // so novel fields from a future prompt revision are also persisted).
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            String field = entry.getKey();

            // Skip the nested maps — they are not COPE field values.
            if ("confidences".equals(field) || "source_snippets".equals(field)) {
                continue;
            }

            String value = entry.getValue() == null ? null : String.valueOf(entry.getValue());

            BigDecimal confidence = extractConfidence(confidences, field);
            String snippet = snippets.containsKey(field)
                    ? String.valueOf(snippets.get(field))
                    : null;

            CopeProfile cp = copeProfileRepo
                    .findBySubmissionIdAndFieldName(sub.getId(), field)
                    .orElseGet(CopeProfile::new);

            // Do NOT overwrite a field the user has manually corrected.
            // The override guard must run BEFORE any mutation so the existing
            // value is never changed even transiently.
            if (cp.getId() != null && cp.isOverriddenByUser()) {
                log.debug("OrchestrationServiceImpl: skipping overridden field={} submissionId={}",
                        field, sub.getId());
                continue;
            }

            cp.setSubmission(sub);
            cp.setFieldName(field);
            cp.setValue(value);
            cp.setConfidence(confidence);
            cp.setSourceSnippet(snippet);

            copeProfileRepo.save(cp);
            savedCount++;
        }

        sub.setStatus(SubmissionStatus.EXTRACTED);
        sub.setLastActivityAt(OffsetDateTime.now());
        submissionRepo.save(sub);

        eventLogger.log(
                sub.getId(),
                msg.getTaskId(),
                "EXTRACTION_COMPLETED",
                "SUCCESS",
                "AI_WORKER",
                Map.of(
                        "fieldCount", savedCount,
                        "payloadKeys", payload.size()
                )
        );

        log.info("OrchestrationServiceImpl: EXTRACTED submissionId={} fieldCount={}",
                sub.getId(), savedCount);
    }

    // -------------------------------------------------------------------------
    // VISION result — stub (ticket F1 / photo join logic)
    // -------------------------------------------------------------------------

    /**
     * Handles a VISION result message.
     * Full implementation lands in ticket F1 (multi-photo join, condition score
     * persistence, photo findings, enrich-after-all-done logic).
     *
     * @throws UnsupportedOperationException until F1 is implemented
     */
    @Transactional
    void handleVisionResult(Submission sub, ResultMessage msg) {
        throw new UnsupportedOperationException(
                "handleVisionResult not yet implemented — see ticket F1 (orchestration/photo join)");
    }

    // -------------------------------------------------------------------------
    // NARRATIVE result — stub (ticket F1)
    // -------------------------------------------------------------------------

    /**
     * Handles a NARRATIVE result message — sets the narrative on the current
     * decision and advances the submission to DECIDED.
     * Full implementation lands in ticket F1.
     *
     * @throws UnsupportedOperationException until F1 is implemented
     */
    @Transactional
    void handleNarrativeResult(Submission sub, ResultMessage msg) {
        throw new UnsupportedOperationException(
                "handleNarrativeResult not yet implemented — see ticket F1 (orchestration)");
    }

    // -------------------------------------------------------------------------
    // applyNarrativeFallback — called by DlqListener when NARRATIVE DLQ fires
    // -------------------------------------------------------------------------

    /**
     * Substitutes a template narrative on the current decision and advances the
     * submission to DECIDED.
     *
     * Invariant #4 (CLAUDE.md): narrative failure MUST NOT produce FAILED_AI.
     * This method is the enforcement point.
     */
    @Override
    @Transactional
    public void applyNarrativeFallback(UUID submissionId, UUID taskId) {
        log.info("OrchestrationServiceImpl: applyNarrativeFallback submissionId={}", submissionId);

        Decision decision = decisionRepo.findBySubmissionIdAndIsCurrentTrue(submissionId)
                .orElse(null);

        if (decision != null) {
            String recommendation = decision.getRecommendation() == null
                    ? "refer"
                    : decision.getRecommendation().toLowerCase();

            String templateNarrative = "Based on the assessed risk factors, this property presents "
                    + recommendation + "-level risk. Manual underwriter review recommended.";

            decision.setNarrative(templateNarrative);
            decision.setNarrativeSource("template-fallback");
            decisionRepo.save(decision);

            log.debug("OrchestrationServiceImpl: narrative fallback applied decisionId={} recommendation={}",
                    decision.getId(), recommendation);
        } else {
            log.warn("OrchestrationServiceImpl: no current decision found for submissionId={} during fallback",
                    submissionId);
        }

        Submission sub = submissionRepo.findById(submissionId)
                .orElseThrow(() -> new IllegalStateException(
                        "Submission not found during narrative fallback: " + submissionId));

        sub.setStatus(SubmissionStatus.DECIDED);
        sub.setLastActivityAt(OffsetDateTime.now());
        submissionRepo.save(sub);

        eventLogger.log(
                submissionId,
                taskId,
                "NARRATIVE_FALLBACK",
                "SUCCESS",
                "SYSTEM",
                Map.of("reason", "DLQ exhausted", "narrativeSource", "template-fallback")
        );
    }

    // -------------------------------------------------------------------------
    // publishSubmissionExtract — stub (ticket F1 / SubmissionService)
    // -------------------------------------------------------------------------

    /**
     * Publishes an EXTRACT task for the given submission and transitions it to
     * PROCESSING. Called by the API controller on POST /submissions/{id}/extract.
     * Full implementation lands in ticket F1 (or whichever ticket owns the
     * extract endpoint).
     *
     * @throws UnsupportedOperationException until the owning ticket is implemented
     */
    public void publishSubmissionExtract(UUID submissionId) {
        throw new UnsupportedOperationException(
                "publishSubmissionExtract not yet implemented — see ticket F1 (extract endpoint)");
    }

    // -------------------------------------------------------------------------
    // runEnrichmentAndScore — stub (ticket F1 / D* + E*)
    // -------------------------------------------------------------------------

    /**
     * Runs enrichment (on a bounded executor) and the rules engine, inserts a new
     * decision version, and publishes a NARRATIVE task.
     * Full implementation lands in ticket F1 after enrichment (D*) and scoring
     * (E*) tickets are complete.
     *
     * @throws UnsupportedOperationException until F1 is implemented
     */
    public void runEnrichmentAndScore(UUID submissionId) {
        throw new UnsupportedOperationException(
                "runEnrichmentAndScore not yet implemented — see ticket F1 (enrichment + scoring integration)");
    }

    // -------------------------------------------------------------------------
    // markFailed — internal helper
    // -------------------------------------------------------------------------

    /**
     * Marks a submission as failed with the given status and reason, and logs the
     * failure event.
     *
     * Called internally when a critical result arrives with status=FAILURE or when
     * the payload is unusable.
     */
    private void markFailed(UUID submissionId, UUID taskId,
                            SubmissionStatus failStatus, String reason) {
        Submission sub = submissionRepo.findById(submissionId)
                .orElseThrow(() -> new IllegalStateException(
                        "Submission not found when marking failed: " + submissionId));

        sub.setStatus(failStatus);
        sub.setFailureReason(reason);
        sub.setLastActivityAt(OffsetDateTime.now());
        submissionRepo.save(sub);

        eventLogger.log(
                submissionId,
                taskId,
                failStatus.name(),
                "FAILURE",
                "SYSTEM",
                Map.of("reason", reason)
        );

        log.error("OrchestrationServiceImpl: submission {} marked {} — {}",
                submissionId, failStatus, reason);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /**
     * Safely coerces a confidence value from the payload map to BigDecimal.
     * Returns null (not 0) when absent so the low-confidence gate can distinguish
     * "not provided" from "provided as zero".
     */
    private BigDecimal extractConfidence(Map<String, Object> confidences, String field) {
        Object raw = confidences.get(field);
        if (raw == null) {
            return null;
        }
        try {
            if (raw instanceof Number num) {
                return BigDecimal.valueOf(num.doubleValue());
            }
            return new BigDecimal(String.valueOf(raw));
        } catch (NumberFormatException e) {
            log.warn("OrchestrationServiceImpl: could not parse confidence for field={}: {}", field, raw);
            return null;
        }
    }
}
