package com.uw.copilot.orchestration;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.uw.copilot.common.EventLogger;
import com.uw.copilot.enrichment.EnrichmentService;
import com.uw.copilot.enrichment.PerilExposure;
import com.uw.copilot.enrichment.PerilExposureRepository;
import com.uw.copilot.messaging.ResultMessage;
import com.uw.copilot.messaging.TaskMessage;
import com.uw.copilot.messaging.TaskPublisher;
import com.uw.copilot.scoring.AuditEntryDTO;
import com.uw.copilot.scoring.RulesEngine;
import com.uw.copilot.scoring.ScoringResult;
import com.uw.copilot.submission.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static com.uw.copilot.common.EventLogger.*;

/**
 * Full implementation of the orchestration state machine (F1 + F2).
 *
 * State transitions follow docs/HLD.md §9. Every transition is:
 *   1. Persisted in the submissions table.
 *   2. Logged in event_logs via EventLogger.
 *   3. Idempotent (DB-derived state, not in-memory counters).
 *
 * Threading:
 *   - handleResult / handleExtractionResult / handleVisionResult / handleNarrativeResult
 *     all run on the RabbitMQ result-consumer thread inside ResultListener's @Transactional.
 *   - runEnrichment is @Async and dispatches to the enrichmentExecutor.
 *   - runScoring runs synchronously after enrichment completes.
 *
 * Invariants enforced:
 *   #1 — score comes from RulesEngine, never an LLM.
 *   #4 — applyNarrativeFallback must NEVER produce FAILED_AI.
 *   #5 — single consumer; never adds concurrency.
 *   #6 — all transitions recorded in event_logs.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrchestrationServiceImpl implements OrchestrationService {

    // --- Review-completion origins (drive the REVIEW_COMPLETED/REVIEW_SKIPPED audit) ---
    static final String REVIEW_ORIGIN_EXPRESS  = "express_path";
    static final String REVIEW_ORIGIN_STEPWISE = "stepwise";
    static final String REVIEW_ORIGIN_WATCHDOG = "watchdog";

    // --- COPE field names (kept as constant so tests are explicit) ---
    private static final List<String> KNOWN_COPE_FIELDS = List.of(
            "construction_type", "year_built", "roof_age", "occupancy_type",
            "sprinklers", "alarm_type", "address", "total_insured_value",
            "stories", "square_footage", "building_age", "roof_type",
            "basement", "heating_type", "security_measures"
    );

    private final SubmissionRepository    submissionRepo;
    private final CopeProfileRepository   copeProfileRepo;
    private final TaskPublisher           taskPublisher;
    private final EventLogger             eventLogger;
    private final PhotoRepository         photoRepo;
    private final DecisionRepository      decisionRepo;
    private final TaskResultRepository    taskResultRepo;
    private final AuditEntryRepository    auditEntryRepo;
    private final PerilExposureRepository perilExposureRepo;
    private final EnrichmentService       enrichmentService;
    private final RulesEngine             rulesEngine;
    private final ObjectMapper            objectMapper;

    // =========================================================================
    // Entry-point — dispatches by taskType
    // =========================================================================

    @Override
    public void handleResult(ResultMessage msg) {
        Submission sub = submissionRepo.findById(msg.getSubmissionId())
                .orElseThrow(() -> new IllegalStateException(
                        "Submission not found: " + msg.getSubmissionId()));

        switch (msg.getTaskType().toUpperCase()) {
            case "EXTRACT"   -> handleExtractionResult(sub, msg);
            case "VISION"    -> handleVisionResult(sub, msg);
            case "NARRATIVE" -> handleNarrativeResult(sub, msg);
            default -> {
                log.warn("OrchestrationServiceImpl: unknown taskType={} submissionId={}",
                        msg.getTaskType(), msg.getSubmissionId());
                eventLogger.log(msg.getSubmissionId(), msg.getTaskId(),
                        "UNKNOWN_TASK_TYPE", "FAILURE", "SYSTEM",
                        Map.of("taskType", msg.getTaskType()));
            }
        }
    }

    // =========================================================================
    // EXTRACT result
    // =========================================================================

    /**
     * Persists COPE profile rows and advances to EXTRACTED.
     * If the submission is express-path, auto-invokes skipReview.
     * The outer @Transactional is opened by ResultListener.
     */
    @Transactional
    void handleExtractionResult(Submission sub, ResultMessage msg) {
        if ("FAILURE".equalsIgnoreCase(msg.getStatus())) {
            log.warn("OrchestrationServiceImpl: EXTRACT FAILURE submissionId={} reason={}",
                    sub.getId(), msg.getErrorMessage());
            markFailedInternal(sub, SubmissionStatus.FAILED_AI,
                    "Extract failed: " + msg.getErrorMessage(), msg.getTaskId());
            return;
        }

        Map<String, Object> payload = msg.getPayload();
        if (payload == null) {
            log.warn("OrchestrationServiceImpl: EXTRACT SUCCESS but null payload submissionId={}",
                    sub.getId());
            markFailedInternal(sub, SubmissionStatus.FAILED_AI,
                    "Extract returned null payload", msg.getTaskId());
            return;
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> confidences = (Map<String, Object>)
                payload.getOrDefault("confidences", Map.of());

        @SuppressWarnings("unchecked")
        Map<String, Object> snippets = (Map<String, Object>)
                payload.getOrDefault("source_snippets", Map.of());

        int savedCount = 0;
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            String field = entry.getKey();
            if ("confidences".equals(field) || "source_snippets".equals(field)) {
                continue;
            }

            String value = entry.getValue() == null ? null : String.valueOf(entry.getValue());
            BigDecimal confidence = extractConfidence(confidences, field);
            String snippet = snippets.containsKey(field)
                    ? String.valueOf(snippets.get(field)) : null;

            CopeProfile cp = copeProfileRepo
                    .findBySubmissionIdAndFieldName(sub.getId(), field)
                    .orElseGet(CopeProfile::new);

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

        eventLogger.log(sub.getId(), msg.getTaskId(), EXTRACTION_COMPLETED, "SUCCESS", "AI_WORKER",
                Map.of("fieldCount", savedCount, "payloadKeys", payload.size()));

        log.info("OrchestrationServiceImpl: EXTRACTED submissionId={} fieldCount={}",
                sub.getId(), savedCount);

        // Express path: skip review automatically
        if (sub.isExpressPath()) {
            log.info("OrchestrationServiceImpl: express-path — auto-skipping review submissionId={}",
                    sub.getId());
            completeReview(sub, REVIEW_ORIGIN_EXPRESS);
        }
    }

    // =========================================================================
    // VISION result — multi-photo join barrier
    // =========================================================================

    /**
     * Persists photo findings and condition score.
     * The photo to update is identified by {@code photoId} in the result payload.
     * After each VISION result, checks whether all photos are DONE; if so, triggers enrichment.
     */
    @Transactional
    void handleVisionResult(Submission sub, ResultMessage msg) {
        if ("FAILURE".equalsIgnoreCase(msg.getStatus())) {
            log.warn("OrchestrationServiceImpl: VISION FAILURE submissionId={} reason={}",
                    sub.getId(), msg.getErrorMessage());
            markFailedInternal(sub, SubmissionStatus.FAILED_AI,
                    "Vision failed: " + msg.getErrorMessage(), msg.getTaskId());
            return;
        }

        Map<String, Object> payload = msg.getPayload();
        if (payload == null) {
            log.warn("OrchestrationServiceImpl: VISION SUCCESS but null payload submissionId={}",
                    sub.getId());
            markFailedInternal(sub, SubmissionStatus.FAILED_AI,
                    "Vision returned null payload", msg.getTaskId());
            return;
        }

        // Locate photo by photoId carried in the payload
        String photoIdStr = (String) payload.get("photoId");
        if (photoIdStr == null) {
            log.warn("OrchestrationServiceImpl: VISION result missing photoId submissionId={}",
                    sub.getId());
            // Gracefully skip — do not fail the whole submission
            return;
        }

        UUID photoId;
        try {
            photoId = UUID.fromString(photoIdStr);
        } catch (IllegalArgumentException e) {
            log.warn("OrchestrationServiceImpl: invalid photoId '{}' submissionId={}",
                    photoIdStr, sub.getId());
            return;
        }

        Photo photo = photoRepo.findById(photoId).orElse(null);
        if (photo == null) {
            log.warn("OrchestrationServiceImpl: photo not found id={} submissionId={}",
                    photoId, sub.getId());
            return;
        }

        // Persist condition score and summary
        Object condScoreRaw = payload.get("conditionScore");
        if (condScoreRaw instanceof Number n) {
            photo.setConditionScore(n.intValue());
        }
        Object summaryRaw = payload.get("summary");
        if (summaryRaw != null) {
            photo.setSummary(String.valueOf(summaryRaw));
        }
        photo.setAnalysisStatus("DONE");
        photoRepo.save(photo);

        eventLogger.log(sub.getId(), msg.getTaskId(), VISION_COMPLETED, "SUCCESS", "AI_WORKER",
                Map.of("photoId", photoIdStr));

        log.info("OrchestrationServiceImpl: photo {} DONE for submission {}",
                photoId, sub.getId());

        // Multi-photo join barrier: only proceed when ALL photos are done
        long pendingCount = photoRepo.countBySubmissionIdAndAnalysisStatus(
                sub.getId(), "PENDING");
        if (pendingCount == 0) {
            log.info("OrchestrationServiceImpl: all photos DONE — starting enrichment submissionId={}",
                    sub.getId());
            runEnrichment(sub);
        } else {
            log.debug("OrchestrationServiceImpl: {} photo(s) still pending submissionId={}",
                    pendingCount, sub.getId());
        }
    }

    // =========================================================================
    // NARRATIVE result
    // =========================================================================

    @Transactional
    void handleNarrativeResult(Submission sub, ResultMessage msg) {
        Decision decision = decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId())
                .orElseThrow(() -> new IllegalStateException(
                        "No current decision for narrative result submissionId=" + sub.getId()));

        if ("SUCCESS".equalsIgnoreCase(msg.getStatus()) && msg.getPayload() != null) {
            Object narrativeRaw = msg.getPayload().get("narrative");
            if (narrativeRaw != null) {
                decision.setNarrative(String.valueOf(narrativeRaw));
                decision.setNarrativeSource("ai");
            }
            Object pricingRaw = msg.getPayload().get("pricingGuidance");
            if (pricingRaw != null) {
                decision.setPricingGuidance(String.valueOf(pricingRaw));
            }
        } else {
            // Failure from the worker (not DLQ — that goes to applyNarrativeFallback)
            // Still advance to DECIDED with a template
            String recommendation = decision.getRecommendation() == null
                    ? "refer" : decision.getRecommendation().toLowerCase();
            decision.setNarrative("Based on the assessed risk factors, this property presents "
                    + recommendation + "-level risk. Manual underwriter review recommended.");
            decision.setNarrativeSource("template-fallback");
        }
        decisionRepo.save(decision);

        sub.setStatus(SubmissionStatus.DECIDED);
        sub.setLastActivityAt(OffsetDateTime.now());
        submissionRepo.save(sub);

        eventLogger.log(sub.getId(), msg.getTaskId(), NARRATIVE_COMPLETED, "SUCCESS", "AI_WORKER",
                Map.of("narrativeSource", decision.getNarrativeSource()));

        log.info("OrchestrationServiceImpl: DECIDED submissionId={}", sub.getId());
    }

    // =========================================================================
    // applyNarrativeFallback — called by DlqListener when NARRATIVE DLQ fires
    // =========================================================================

    /**
     * Invariant #4: narrative failure MUST NOT produce FAILED_AI.
     */
    @Override
    @Transactional
    public void applyNarrativeFallback(UUID submissionId, UUID taskId) {
        log.info("OrchestrationServiceImpl: applyNarrativeFallback submissionId={}", submissionId);

        Decision decision = decisionRepo.findBySubmissionIdAndIsCurrentTrue(submissionId)
                .orElse(null);

        if (decision != null) {
            String recommendation = decision.getRecommendation() == null
                    ? "refer" : decision.getRecommendation().toLowerCase();
            decision.setNarrative("Based on the assessed risk factors, this property presents "
                    + recommendation + "-level risk. Manual underwriter review recommended.");
            decision.setNarrativeSource("template-fallback");
            decisionRepo.save(decision);

            log.debug("OrchestrationServiceImpl: narrative fallback applied decisionId={}", decision.getId());
        } else {
            log.warn("OrchestrationServiceImpl: no current decision for submissionId={} during fallback",
                    submissionId);
        }

        Submission sub = submissionRepo.findById(submissionId)
                .orElseThrow(() -> new IllegalStateException(
                        "Submission not found during narrative fallback: " + submissionId));

        sub.setStatus(SubmissionStatus.DECIDED);
        sub.setLastActivityAt(OffsetDateTime.now());
        submissionRepo.save(sub);

        eventLogger.log(submissionId, taskId, NARRATIVE_FALLBACK, "SUCCESS", "SYSTEM",
                Map.of("reason", "DLQ exhausted", "narrativeSource", "template-fallback"));
    }

    // =========================================================================
    // API trigger methods
    // =========================================================================

    /**
     * Stepwise: publish EXTRACT, advance to PROCESSING.
     * Called by POST /submissions/{id}/extract.
     */
    @Override
    @Transactional
    public void startExtraction(UUID submissionId) {
        Submission sub = findOrThrow(submissionId);
        if (sub.getStatus() != SubmissionStatus.DRAFT) {
            throw new IllegalStateException(
                    "Cannot start extraction: submission " + submissionId
                    + " is in status " + sub.getStatus() + " (expected DRAFT)");
        }

        TaskMessage task = TaskMessage.builder()
                .taskId(UUID.randomUUID())
                .submissionId(submissionId)
                .taskType("EXTRACT")
                .payload(Map.of("submissionText", sub.getRawText()))
                .retryCount(0)
                .build();
        taskPublisher.publishTextTask(task);

        sub.setStatus(SubmissionStatus.PROCESSING);
        sub.setLastActivityAt(OffsetDateTime.now());
        submissionRepo.save(sub);

        eventLogger.log(submissionId, task.getTaskId(), EXTRACTION_PUBLISHED, "SUCCESS", "SYSTEM", null);

        log.info("OrchestrationServiceImpl: EXTRACT published submissionId={} taskId={}",
                submissionId, task.getTaskId());
    }

    /**
     * Express path: sets expressPath=true then starts extraction.
     * The handleExtractionResult callback will auto-call skipReview when EXTRACTED.
     */
    @Override
    @Transactional
    public void evaluateExpress(UUID submissionId) {
        Submission sub = findOrThrow(submissionId);
        if (sub.getStatus() != SubmissionStatus.DRAFT) {
            throw new IllegalStateException(
                    "Cannot evaluate: submission " + submissionId
                    + " is in status " + sub.getStatus() + " (expected DRAFT)");
        }
        sub.setExpressPath(true);
        submissionRepo.save(sub);
        startExtraction(submissionId);
    }

    // =========================================================================
    // skipReview — transitions EXTRACTED → REVIEWED and continues the pipeline
    // =========================================================================

    /**
     * Auto-skip COPE review for express-path submissions.
     * Called from handleExtractionResult when expressPath=true,
     * or directly from the stepwise API once the user reviews and confirms.
     */
    @Transactional
    public void skipReview(UUID submissionId) {
        Submission sub = findOrThrow(submissionId);
        completeReview(sub, REVIEW_ORIGIN_EXPRESS);
    }

    // Internal variant that reuses an already-loaded Submission.
    // Origin decides the audit event: a stepwise trigger means a human actually
    // reviewed the COPE profile (REVIEW_COMPLETED); express/watchdog means the
    // review step was skipped (REVIEW_SKIPPED, with the accurate reason).
    private void completeReview(Submission sub, String origin) {
        if (sub.getStatus() != SubmissionStatus.EXTRACTED) {
            log.debug("OrchestrationServiceImpl: completeReview ignored — status={} submissionId={}",
                    sub.getStatus(), sub.getId());
            return;
        }

        if (REVIEW_ORIGIN_STEPWISE.equals(origin)) {
            eventLogger.log(sub.getId(), null, REVIEW_COMPLETED, "SUCCESS", "USER",
                    Map.of("reason", "stepwise_api"));
        } else {
            eventLogger.log(sub.getId(), null, REVIEW_SKIPPED, "SUCCESS", "SYSTEM",
                    Map.of("reason", origin));
        }

        sub.setStatus(SubmissionStatus.REVIEWED);
        sub.setLastActivityAt(OffsetDateTime.now());
        submissionRepo.save(sub);

        log.info("OrchestrationServiceImpl: REVIEWED ({}) submissionId={}", origin, sub.getId());

        // Trigger next step: vision or enrichment
        long pendingPhotos = photoRepo.countBySubmissionIdAndAnalysisStatus(
                sub.getId(), "PENDING");
        if (pendingPhotos > 0) {
            publishVisionTasks(sub);
        } else {
            runEnrichment(sub);
        }
    }

    // =========================================================================
    // publishVisionTasks
    // =========================================================================

    /**
     * Publishes one VISION task per pending photo.
     * Sets submission status to PROCESSING to indicate vision is in-flight.
     */
    @Transactional
    public void publishVisionTasks(Submission sub) {
        List<Photo> photos = photoRepo.findBySubmissionId(sub.getId());
        int published = 0;

        for (Photo photo : photos) {
            if (!"PENDING".equals(photo.getAnalysisStatus())) {
                continue;
            }
            TaskMessage task = TaskMessage.builder()
                    .taskId(UUID.randomUUID())
                    .submissionId(sub.getId())
                    .taskType("VISION")
                    .payload(Map.of(
                            "imageBase64", stripDataUriPrefix(photo.getImageRef()),
                            "photoId", photo.getId().toString()))
                    .retryCount(0)
                    .build();
            taskPublisher.publishVisionTask(task);
            published++;

            eventLogger.log(sub.getId(), task.getTaskId(), VISION_PUBLISHED, "SUCCESS", "SYSTEM",
                    Map.of("photoId", photo.getId().toString()));
        }

        if (published > 0) {
            // Keep PROCESSING while vision results are in-flight
            sub.setStatus(SubmissionStatus.PROCESSING);
            sub.setLastActivityAt(OffsetDateTime.now());
            submissionRepo.save(sub);
            log.info("OrchestrationServiceImpl: published {} vision task(s) submissionId={}",
                    published, sub.getId());
        }
    }

    /**
     * Photos are stored as data URIs ({@code data:image/png;base64,<payload>}) for the
     * frontend, but the VISION task contract is raw base64 — Ollama rejects the
     * {@code data:} prefix ("illegal base64 data at input byte 4").
     */
    private static String stripDataUriPrefix(String imageRef) {
        if (imageRef != null && imageRef.startsWith("data:")) {
            int comma = imageRef.indexOf(',');
            if (comma >= 0) {
                return imageRef.substring(comma + 1);
            }
        }
        return imageRef;
    }

    // =========================================================================
    // runEnrichment — dispatched on enrichmentExecutor
    // =========================================================================

    /**
     * Dispatches enrichment on the enrichmentExecutor (not the RabbitMQ consumer thread).
     * Completion triggers runScoring via the EnrichmentService callback.
     *
     * We kick off EnrichmentService.enrich() here and chain runScoring via thenRun.
     */
    public void runEnrichment(Submission sub) {
        String address  = getCopeValue(sub.getId(), "address");
        String occupancy = getCopeValue(sub.getId(), "occupancy_type");

        enrichmentService.enrich(sub.getId(), address, occupancy)
                .thenAccept(performed -> {
                    if (!performed) {
                        // Duplicate trigger (e.g. /enrich then /score while the first run
                        // was in flight) — the winning run already chained scoring.
                        log.info("OrchestrationServiceImpl: enrichment skipped (already done/in progress) submissionId={}",
                                sub.getId());
                        return;
                    }
                    eventLogger.log(sub.getId(), null, ENRICHMENT_COMPLETED, "SUCCESS", "SYSTEM",
                            Map.of("address", address != null ? address : ""));
                    try {
                        runScoring(sub.getId());
                    } catch (Exception e) {
                        log.error("OrchestrationServiceImpl: scoring failed after enrichment submissionId={}",
                                sub.getId(), e);
                    }
                })
                .exceptionally(ex -> {
                    log.error("OrchestrationServiceImpl: enrichment failed submissionId={}",
                            sub.getId(), ex);
                    markFailed(sub.getId(), SubmissionStatus.FAILED_ENRICHMENT,
                            "Enrichment failed: " + ex.getMessage());
                    return null;
                });
    }

    // =========================================================================
    // runScoring — runs on enrichmentExecutor after runEnrichment completes
    // =========================================================================

    /**
     * Loads COPE + perils + photos, calls the rules engine, persists a new
     * Decision version, saves audit entries, and publishes a NARRATIVE task.
     */
    @Transactional
    public void runScoring(UUID submissionId) {
        Submission sub = findOrThrow(submissionId);

        // Re-load enriched state after enrich() committed
        List<CopeProfile> profiles = copeProfileRepo.findBySubmissionId(submissionId);
        Map<String, String> profileMap = new HashMap<>();
        for (CopeProfile p : profiles) {
            profileMap.put(p.getFieldName(), p.getValue() != null ? p.getValue() : "");
            // Inject confidence and override flags for the gates
            if (p.getConfidence() != null) {
                profileMap.put("confidence_" + p.getFieldName(),
                        String.valueOf(p.getConfidence().doubleValue()));
            }
            if (p.isOverriddenByUser()) {
                profileMap.put("overridden_" + p.getFieldName(), "true");
            }
        }

        Map<String, Double> confidences = new HashMap<>();
        for (CopeProfile p : profiles) {
            if (p.getConfidence() != null) {
                confidences.put(p.getFieldName(), p.getConfidence().doubleValue());
            }
        }

        List<PerilExposure> perils = perilExposureRepo.findBySubmissionId(submissionId);
        List<Photo> photos = photoRepo.findBySubmissionId(submissionId);

        ScoringResult result;
        try {
            result = rulesEngine.evaluate(profileMap, confidences, perils, photos);
        } catch (IllegalStateException e) {
            // Missing TIV → FAILED_SCORING (markFailed logs the FAILED_SCORING event)
            log.error("OrchestrationServiceImpl: scoring prerequisite missing submissionId={}: {}",
                    submissionId, e.getMessage());
            markFailed(submissionId, SubmissionStatus.FAILED_SCORING, e.getMessage());
            return;
        }

        // Version management: find max version, mark previous not current, insert new
        int nextVersion = decisionRepo.findBySubmissionIdOrderByVersionAsc(submissionId)
                .stream().mapToInt(Decision::getVersion).max().orElse(0) + 1;

        decisionRepo.findBySubmissionIdAndIsCurrentTrue(submissionId)
                .ifPresent(prev -> {
                    prev.setCurrent(false);
                    decisionRepo.save(prev);
                });

        Decision decision = Decision.builder()
                .submission(sub)
                .version(nextVersion)
                .isCurrent(true)
                .compositeScore(result.score())
                .recommendation(result.recommendation())
                .reviewStatus("AI_PROPOSED")
                .build();
        decision = decisionRepo.save(decision);

        // Persist audit entries
        for (AuditEntryDTO a : result.auditEntries()) {
            AuditEntry entry = AuditEntry.builder()
                    .decision(decision)
                    .factor(a.factor())
                    .impact(a.impact())
                    .explanation(a.explanation())
                    .build();
            auditEntryRepo.save(entry);
        }

        // Persist exposure flags as JSON string
        if (!result.exposureFlags().isEmpty()) {
            try {
                decision.setExposureFlags(objectMapper.writeValueAsString(result.exposureFlags()));
                decisionRepo.save(decision);
            } catch (JsonProcessingException e) {
                log.warn("OrchestrationServiceImpl: could not serialize exposure flags submissionId={}",
                        submissionId);
            }
        }

        sub.setStatus(SubmissionStatus.SCORED);
        sub.setLastActivityAt(OffsetDateTime.now());
        submissionRepo.save(sub);

        eventLogger.log(submissionId, null, SCORING_COMPLETED, "SUCCESS", "RULES_ENGINE",
                Map.of("score", result.score(),
                       "band", result.recommendation(),
                       "version", nextVersion));

        log.info("OrchestrationServiceImpl: SCORED submissionId={} score={} band={} v{}",
                submissionId, result.score(), result.recommendation(), nextVersion);

        // Publish narrative task
        TaskMessage narrativeTask = TaskMessage.builder()
                .taskId(UUID.randomUUID())
                .submissionId(submissionId)
                .taskType("NARRATIVE")
                .payload(Map.of(
                        "compositeScore", String.valueOf(result.score()),
                        "recommendation", result.recommendation()))
                .retryCount(0)
                .build();
        taskPublisher.publishNarrativeTask(narrativeTask);

        eventLogger.log(submissionId, narrativeTask.getTaskId(), NARRATIVE_PUBLISHED,
                "SUCCESS", "SYSTEM", null);
    }

    // =========================================================================
    // Watchdog republish — F3
    // =========================================================================

    /**
     * Re-publishes the pending task for a stale submission based on current status.
     * Idempotent: duplicate publishes are absorbed by the result-listener's
     * task_results idempotency guard.
     */
    @Override
    public void republishPendingTask(Submission sub) {
        republishPendingTask(sub, REVIEW_ORIGIN_WATCHDOG);
    }

    @Override
    public void republishPendingTask(Submission sub, String origin) {
        SubmissionStatus status = sub.getStatus();
        log.info("OrchestrationServiceImpl: republishing (origin={}) for submissionId={} status={}",
                origin, sub.getId(), status);

        switch (status) {
            case DRAFT -> {
                // Nothing published yet — just log; the UI must re-trigger
                log.warn("OrchestrationServiceImpl: DRAFT submission stale, no task to republish submissionId={}",
                        sub.getId());
            }
            case PROCESSING -> {
                // Could be stuck waiting for EXTRACT or VISION result
                long pendingPhotos = photoRepo.countBySubmissionIdAndAnalysisStatus(
                        sub.getId(), "PENDING");
                if (pendingPhotos > 0) {
                    // Re-publish vision tasks for pending photos
                    publishVisionTasks(sub);
                } else {
                    // Re-publish extract task
                    TaskMessage task = TaskMessage.builder()
                            .taskId(UUID.randomUUID())
                            .submissionId(sub.getId())
                            .taskType("EXTRACT")
                            .payload(Map.of("submissionText", sub.getRawText()))
                            .retryCount(0)
                            .build();
                    taskPublisher.publishTextTask(task);
                    eventLogger.log(sub.getId(), task.getTaskId(),
                            EXTRACTION_PUBLISHED, "SUCCESS", "SYSTEM",
                            Map.of("reason", "watchdog_republish"));
                }
            }
            case EXTRACTED -> {
                // Called via POST /enrich from the stepwise UI after the human reviews COPE
                // (origin=stepwise → REVIEW_COMPLETED), or by the watchdog for a stale
                // submission (origin=watchdog → REVIEW_SKIPPED).
                completeReview(sub, origin);
            }
            case REVIEWED -> {
                // Stuck after review — kick off vision or enrichment
                long pendingPhotos = photoRepo.countBySubmissionIdAndAnalysisStatus(
                        sub.getId(), "PENDING");
                if (pendingPhotos > 0) {
                    publishVisionTasks(sub);
                } else {
                    runEnrichment(sub);
                }
            }
            case ENRICHED -> {
                // Enrichment done but scoring never ran — re-run scoring
                try {
                    runScoring(sub.getId());
                } catch (Exception e) {
                    log.error("OrchestrationServiceImpl: watchdog re-scoring failed submissionId={}",
                            sub.getId(), e);
                }
            }
            case SCORED -> {
                // Re-publish narrative task
                Decision decision = decisionRepo
                        .findBySubmissionIdAndIsCurrentTrue(sub.getId())
                        .orElse(null);
                if (decision != null) {
                    TaskMessage task = TaskMessage.builder()
                            .taskId(UUID.randomUUID())
                            .submissionId(sub.getId())
                            .taskType("NARRATIVE")
                            .payload(Map.of(
                                    "compositeScore", String.valueOf(decision.getCompositeScore()),
                                    "recommendation", decision.getRecommendation()))
                            .retryCount(0)
                            .build();
                    taskPublisher.publishNarrativeTask(task);
                    eventLogger.log(sub.getId(), task.getTaskId(), NARRATIVE_PUBLISHED,
                            "SUCCESS", "SYSTEM", Map.of("reason", "watchdog_republish"));
                }
            }
            default -> log.debug("OrchestrationServiceImpl: no watchdog action for status={}", status);
        }
    }

    // =========================================================================
    // markFailed — public variant (for Watchdog + DlqListener paths)
    // =========================================================================

    @Transactional
    public void markFailed(UUID submissionId, SubmissionStatus failStatus, String reason) {
        Submission sub = findOrThrow(submissionId);
        markFailedInternal(sub, failStatus, reason, null);
    }

    // =========================================================================
    // Internal helpers
    // =========================================================================

    private void markFailedInternal(Submission sub, SubmissionStatus failStatus,
                                    String reason, UUID taskId) {
        sub.setStatus(failStatus);
        sub.setFailureReason(reason);
        sub.setLastActivityAt(OffsetDateTime.now());
        submissionRepo.save(sub);

        eventLogger.log(sub.getId(), taskId, failStatus.name(), "FAILURE", "SYSTEM",
                Map.of("reason", reason));

        log.error("OrchestrationServiceImpl: submission {} marked {} — {}",
                sub.getId(), failStatus, reason);
    }

    private Submission findOrThrow(UUID submissionId) {
        return submissionRepo.findById(submissionId)
                .orElseThrow(() -> new IllegalStateException(
                        "Submission not found: " + submissionId));
    }

    private String getCopeValue(UUID submissionId, String field) {
        return copeProfileRepo.findBySubmissionIdAndFieldName(submissionId, field)
                .map(CopeProfile::getValue)
                .orElse(null);
    }

    private BigDecimal extractConfidence(Map<String, Object> confidences, String field) {
        Object raw = confidences.get(field);
        if (raw == null) return null;
        try {
            if (raw instanceof Number num) {
                return BigDecimal.valueOf(num.doubleValue());
            }
            return new BigDecimal(String.valueOf(raw));
        } catch (NumberFormatException e) {
            log.warn("OrchestrationServiceImpl: could not parse confidence field={}: {}", field, raw);
            return null;
        }
    }
}
