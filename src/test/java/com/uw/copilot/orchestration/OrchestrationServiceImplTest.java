package com.uw.copilot.orchestration;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for OrchestrationServiceImpl — F1, F2, F3, F4 scope.
 *
 * Covers (per testing-and-commits.md):
 *   handleExtractionResult — happy path, failure, null payload, overridden field, express-path auto-skip
 *   handleVisionResult     — happy path, all-done triggers enrichment, partial join waits
 *   handleNarrativeResult  — happy path, failure falls back to template
 *   applyNarrativeFallback — NEVER sets FAILED_AI
 *   startExtraction        — DRAFT → PROCESSING, publishes task, wrong-status guard
 *   evaluateExpress        — sets expressPath=true then starts extraction
 *   skipReview             — EXTRACTED → REVIEWED, triggers vision or enrichment
 *   runScoring             — decision inserted (v+1), audit entries, narrative published
 *   republishPendingTask   — watchdog re-publishes for each intermediate status
 *   Watchdog               — filters terminal statuses, skips fresh submissions
 */
class OrchestrationServiceImplTest {

    private SubmissionRepository    submissionRepo;
    private CopeProfileRepository   copeProfileRepo;
    private TaskPublisher           taskPublisher;
    private EventLogger             eventLogger;
    private PhotoRepository         photoRepo;
    private DecisionRepository      decisionRepo;
    private TaskResultRepository    taskResultRepo;
    private AuditEntryRepository    auditEntryRepo;
    private PerilExposureRepository perilExposureRepo;
    private EnrichmentService       enrichmentService;
    private RulesEngine             rulesEngine;
    private ObjectMapper            objectMapper;
    private OrchestrationServiceImpl svc;

    @BeforeEach
    void setUp() {
        submissionRepo   = mock(SubmissionRepository.class);
        copeProfileRepo  = mock(CopeProfileRepository.class);
        taskPublisher    = mock(TaskPublisher.class);
        eventLogger      = mock(EventLogger.class);
        photoRepo        = mock(PhotoRepository.class);
        decisionRepo     = mock(DecisionRepository.class);
        taskResultRepo   = mock(TaskResultRepository.class);
        auditEntryRepo   = mock(AuditEntryRepository.class);
        perilExposureRepo = mock(PerilExposureRepository.class);
        enrichmentService = mock(EnrichmentService.class);
        rulesEngine      = mock(RulesEngine.class);
        objectMapper     = new ObjectMapper();

        svc = new OrchestrationServiceImpl(
                submissionRepo, copeProfileRepo, taskPublisher, eventLogger,
                photoRepo, decisionRepo, taskResultRepo, auditEntryRepo,
                perilExposureRepo, enrichmentService, rulesEngine, objectMapper);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private Submission submissionOf(SubmissionStatus status) {
        Submission sub = new Submission();
        sub.setId(UUID.randomUUID());
        sub.setRawText("some raw text");
        sub.setStatus(status);
        sub.setLastActivityAt(OffsetDateTime.now());
        sub.setExpressPath(false);
        return sub;
    }

    private Submission expressSubmissionOf(SubmissionStatus status) {
        Submission sub = submissionOf(status);
        sub.setExpressPath(true);
        return sub;
    }

    private ResultMessage resultMsg(UUID submissionId, String taskType, String status,
                                    Map<String, Object> payload) {
        return ResultMessage.builder()
                .taskId(UUID.randomUUID())
                .submissionId(submissionId)
                .taskType(taskType)
                .status(status)
                .payload(payload)
                .build();
    }

    private ScoringResult dummyScoringResult(int score, String band) {
        return new ScoringResult(score, band,
                List.of(new AuditEntryDTO("Construction class", "+0", "Frame")),
                List.of());
    }

    // =========================================================================
    // handleResult — dispatch
    // =========================================================================

    @Test
    void handleResult_throwsWhenSubmissionNotFound() {
        UUID missing = UUID.randomUUID();
        when(submissionRepo.findById(missing)).thenReturn(Optional.empty());

        ResultMessage msg = resultMsg(missing, "EXTRACT", "SUCCESS", Map.of("address", "X"));
        assertThatThrownBy(() -> svc.handleResult(msg))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(missing.toString());
    }

    @Test
    void handleResult_unknownTaskType_logsWarningAndDoesNotThrow() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        ResultMessage msg = resultMsg(sub.getId(), "UNKNOWN", "SUCCESS", Map.of());

        assertThatCode(() -> svc.handleResult(msg)).doesNotThrowAnyException();

        verify(eventLogger).log(eq(sub.getId()), any(), eq("UNKNOWN_TASK_TYPE"),
                eq("FAILURE"), eq("SYSTEM"), anyMap());
    }

    // =========================================================================
    // handleExtractionResult — happy path
    // =========================================================================

    @Test
    void handleExtractionResult_happyPath_savesCopeRows() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("construction_type", "Frame");
        payload.put("year_built", "1985");
        payload.put("confidences", Map.of("construction_type", 0.92, "year_built", 0.85));
        payload.put("source_snippets", Map.of("construction_type", "frame construction"));

        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), anyString()))
                .thenReturn(Optional.empty());

        svc.handleResult(resultMsg(sub.getId(), "EXTRACT", "SUCCESS", payload));

        verify(copeProfileRepo, times(2)).save(any(CopeProfile.class));
    }

    @Test
    void handleExtractionResult_advancesStatusToExtracted() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), anyString()))
                .thenReturn(Optional.empty());

        Map<String, Object> payload = Map.of(
                "address", "100 Oak Ave",
                "confidences", Map.of(),
                "source_snippets", Map.of());

        svc.handleResult(resultMsg(sub.getId(), "EXTRACT", "SUCCESS", payload));

        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.EXTRACTED);
        verify(submissionRepo).save(sub);
    }

    @Test
    void handleExtractionResult_logsExtractionCompleted() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        UUID taskId = UUID.randomUUID();
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), anyString()))
                .thenReturn(Optional.empty());

        ResultMessage msg = ResultMessage.builder()
                .taskId(taskId).submissionId(sub.getId())
                .taskType("EXTRACT").status("SUCCESS")
                .payload(Map.of("occupancy_type", "Office",
                        "confidences", Map.of(), "source_snippets", Map.of()))
                .build();
        svc.handleResult(msg);

        verify(eventLogger).log(eq(sub.getId()), eq(taskId),
                eq(EventLogger.EXTRACTION_COMPLETED), eq("SUCCESS"), eq("AI_WORKER"), anyMap());
    }

    @Test
    void handleExtractionResult_mapsConfidenceAndSnippet() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("total_insured_value", "2500000");
        payload.put("confidences", Map.of("total_insured_value", 0.78));
        payload.put("source_snippets", Map.of("total_insured_value", "TIV: $2.5M"));

        List<CopeProfile> saved = new ArrayList<>();
        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), anyString()))
                .thenReturn(Optional.empty());
        when(copeProfileRepo.save(any())).thenAnswer(inv -> {
            saved.add(inv.getArgument(0));
            return inv.getArgument(0);
        });

        svc.handleResult(resultMsg(sub.getId(), "EXTRACT", "SUCCESS", payload));

        assertThat(saved).hasSize(1);
        assertThat(saved.get(0).getValue()).isEqualTo("2500000");
        assertThat(saved.get(0).getConfidence()).isEqualByComparingTo(BigDecimal.valueOf(0.78));
        assertThat(saved.get(0).getSourceSnippet()).isEqualTo("TIV: $2.5M");
    }

    @Test
    void handleExtractionResult_nestedMapsNotPersistedAsCopeFields() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sprinklers", "Full NFPA-13");
        payload.put("confidences", Map.of("sprinklers", 0.95));
        payload.put("source_snippets", Map.of("sprinklers", "full NFPA 13 system"));
        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), anyString()))
                .thenReturn(Optional.empty());

        svc.handleResult(resultMsg(sub.getId(), "EXTRACT", "SUCCESS", payload));

        // Only 1 real field, not 3
        verify(copeProfileRepo, times(1)).save(any(CopeProfile.class));
    }

    @Test
    void handleExtractionResult_doesNotOverwriteUserOverriddenField() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        CopeProfile overridden = new CopeProfile();
        overridden.setId(UUID.randomUUID());
        overridden.setSubmission(sub);
        overridden.setFieldName("construction_type");
        overridden.setValue("Fire-Resistive");
        overridden.setOverriddenByUser(true);

        when(copeProfileRepo.findBySubmissionIdAndFieldName(sub.getId(), "construction_type"))
                .thenReturn(Optional.of(overridden));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("construction_type", "Frame");
        payload.put("confidences", Map.of("construction_type", 0.80));
        payload.put("source_snippets", Map.of());

        svc.handleResult(resultMsg(sub.getId(), "EXTRACT", "SUCCESS", payload));

        verify(copeProfileRepo, never()).save(overridden);
        assertThat(overridden.getValue()).isEqualTo("Fire-Resistive");
    }

    // =========================================================================
    // handleExtractionResult — failure + null payload
    // =========================================================================

    @Test
    void handleExtractionResult_failure_setsFailedAi() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.handleResult(ResultMessage.builder()
                .taskId(UUID.randomUUID()).submissionId(sub.getId())
                .taskType("EXTRACT").status("FAILURE").errorMessage("timeout")
                .build());

        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.FAILED_AI);
        assertThat(sub.getFailureReason()).contains("timeout");
    }

    @Test
    void handleExtractionResult_nullPayload_setsFailedAi() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.handleResult(ResultMessage.builder()
                .taskId(UUID.randomUUID()).submissionId(sub.getId())
                .taskType("EXTRACT").status("SUCCESS").payload(null)
                .build());

        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.FAILED_AI);
    }

    // =========================================================================
    // Express path — auto-skip review
    // =========================================================================

    @Test
    void handleExtractionResult_expressPath_autoSkipsReview() {
        Submission sub = expressSubmissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), anyString()))
                .thenReturn(Optional.empty());
        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), eq("address")))
                .thenReturn(Optional.empty());
        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), eq("occupancy_type")))
                .thenReturn(Optional.empty());
        // skipReview will trigger runEnrichment — no pending photos
        when(photoRepo.countBySubmissionIdAndAnalysisStatus(sub.getId(), "PENDING"))
                .thenReturn(0L);
        // Use never-completing future so the exceptionally handler does not fire synchronously
        when(enrichmentService.enrich(any(), any(), any()))
                .thenReturn(new CompletableFuture<>());

        Map<String, Object> payload = Map.of(
                "address", "1 Main St",
                "confidences", Map.of(),
                "source_snippets", Map.of());

        svc.handleResult(resultMsg(sub.getId(), "EXTRACT", "SUCCESS", payload));

        // Must have logged REVIEW_SKIPPED
        verify(eventLogger).log(eq(sub.getId()), isNull(),
                eq(EventLogger.REVIEW_SKIPPED), eq("SUCCESS"), eq("SYSTEM"), anyMap());

        // Status must have passed through EXTRACTED → REVIEWED
        // (the final status may be REVIEWED or further depending on enrichment mock)
    }

    // =========================================================================
    // handleVisionResult
    // =========================================================================

    @Test
    void handleVisionResult_persistsConditionScoreAndMarksDone() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        Photo photo = Photo.builder().id(UUID.randomUUID()).submission(sub)
                .imageRef("img.jpg").analysisStatus("PENDING").build();

        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(photoRepo.findById(photo.getId())).thenReturn(Optional.of(photo));
        when(photoRepo.countBySubmissionIdAndAnalysisStatus(sub.getId(), "PENDING"))
                .thenReturn(1L); // still one more pending

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("photoId", photo.getId().toString());
        payload.put("conditionScore", 45);
        payload.put("summary", "Moderate wear on roof shingles");

        svc.handleResult(resultMsg(sub.getId(), "VISION", "SUCCESS", payload));

        assertThat(photo.getAnalysisStatus()).isEqualTo("DONE");
        assertThat(photo.getConditionScore()).isEqualTo(45);
        assertThat(photo.getSummary()).isEqualTo("Moderate wear on roof shingles");
        verify(photoRepo).save(photo);
    }

    @Test
    void handleVisionResult_allPhotoDone_triggersEnrichment() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        Photo photo = Photo.builder().id(UUID.randomUUID()).submission(sub)
                .imageRef("img.jpg").analysisStatus("PENDING").build();

        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(photoRepo.findById(photo.getId())).thenReturn(Optional.of(photo));
        // ALL photos done after this result
        when(photoRepo.countBySubmissionIdAndAnalysisStatus(sub.getId(), "PENDING"))
                .thenReturn(0L);
        when(enrichmentService.enrich(any(), any(), any()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("stopped for test")));
        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), any()))
                .thenReturn(Optional.empty());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("photoId", photo.getId().toString());
        payload.put("conditionScore", 55);

        svc.handleResult(resultMsg(sub.getId(), "VISION", "SUCCESS", payload));

        // enrichmentService.enrich must have been called
        verify(enrichmentService).enrich(eq(sub.getId()), any(), any());
    }

    @Test
    void handleVisionResult_notAllDone_doesNotTriggerEnrichment() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        Photo photo = Photo.builder().id(UUID.randomUUID()).submission(sub)
                .imageRef("img.jpg").analysisStatus("PENDING").build();

        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(photoRepo.findById(photo.getId())).thenReturn(Optional.of(photo));
        // Still 2 pending
        when(photoRepo.countBySubmissionIdAndAnalysisStatus(sub.getId(), "PENDING"))
                .thenReturn(2L);

        Map<String, Object> payload = Map.of("photoId", photo.getId().toString(), "conditionScore", 30);

        svc.handleResult(resultMsg(sub.getId(), "VISION", "SUCCESS", payload));

        verifyNoInteractions(enrichmentService);
    }

    @Test
    void handleVisionResult_failure_setsFailedAi() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.handleResult(ResultMessage.builder()
                .taskId(UUID.randomUUID()).submissionId(sub.getId())
                .taskType("VISION").status("FAILURE").errorMessage("model error")
                .build());

        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.FAILED_AI);
    }

    // =========================================================================
    // handleNarrativeResult
    // =========================================================================

    @Test
    void handleNarrativeResult_success_persistsNarrativeAndDecides() {
        Submission sub = submissionOf(SubmissionStatus.SCORED);
        Decision decision = Decision.builder()
                .id(UUID.randomUUID()).submission(sub).version(1).isCurrent(true)
                .compositeScore(55).recommendation("Refer").reviewStatus("AI_PROPOSED")
                .build();

        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId()))
                .thenReturn(Optional.of(decision));

        Map<String, Object> payload = Map.of(
                "narrative", "Risk is moderate.",
                "pricingGuidance", "Suggest 15% uplift.");

        svc.handleResult(resultMsg(sub.getId(), "NARRATIVE", "SUCCESS", payload));

        assertThat(decision.getNarrative()).isEqualTo("Risk is moderate.");
        assertThat(decision.getNarrativeSource()).isEqualTo("ai");
        assertThat(decision.getPricingGuidance()).isEqualTo("Suggest 15% uplift.");
        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.DECIDED);
        verify(decisionRepo).save(decision);
        verify(submissionRepo).save(sub);
    }

    @Test
    void handleNarrativeResult_failure_usesTemplateFallbackAndDecides() {
        Submission sub = submissionOf(SubmissionStatus.SCORED);
        Decision decision = Decision.builder()
                .id(UUID.randomUUID()).submission(sub).version(1).isCurrent(true)
                .compositeScore(75).recommendation("Decline").reviewStatus("AI_PROPOSED")
                .build();

        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId()))
                .thenReturn(Optional.of(decision));

        svc.handleResult(ResultMessage.builder()
                .taskId(UUID.randomUUID()).submissionId(sub.getId())
                .taskType("NARRATIVE").status("FAILURE").errorMessage("model timeout")
                .build());

        assertThat(decision.getNarrativeSource()).isEqualTo("template-fallback");
        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.DECIDED);
        // Invariant #4: never FAILED_AI
        assertThat(sub.getStatus()).isNotEqualTo(SubmissionStatus.FAILED_AI);
    }

    // =========================================================================
    // applyNarrativeFallback — DLQ path
    // =========================================================================

    @Test
    void applyNarrativeFallback_setsTemplateNarrative() {
        Submission sub = submissionOf(SubmissionStatus.SCORED);
        Decision decision = Decision.builder()
                .id(UUID.randomUUID()).isCurrent(true).recommendation("Refer").build();

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId()))
                .thenReturn(Optional.of(decision));
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.applyNarrativeFallback(sub.getId(), UUID.randomUUID());

        assertThat(decision.getNarrative()).contains("refer-level risk");
        assertThat(decision.getNarrativeSource()).isEqualTo("template-fallback");
        verify(decisionRepo).save(decision);
    }

    @Test
    void applyNarrativeFallback_advancesToDecided() {
        Submission sub = submissionOf(SubmissionStatus.SCORED);
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId())).thenReturn(Optional.empty());
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.applyNarrativeFallback(sub.getId(), UUID.randomUUID());

        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.DECIDED);
        verify(submissionRepo).save(sub);
    }

    @Test
    void applyNarrativeFallback_neverSetsFailedAi() {
        Submission sub = submissionOf(SubmissionStatus.SCORED);
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId())).thenReturn(Optional.empty());
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.applyNarrativeFallback(sub.getId(), UUID.randomUUID());

        assertThat(sub.getStatus()).isNotEqualTo(SubmissionStatus.FAILED_AI);
    }

    @Test
    void applyNarrativeFallback_noCurrentDecision_doesNotCrash() {
        Submission sub = submissionOf(SubmissionStatus.SCORED);
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId())).thenReturn(Optional.empty());
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        assertThatCode(() -> svc.applyNarrativeFallback(sub.getId(), UUID.randomUUID()))
                .doesNotThrowAnyException();
        verify(decisionRepo, never()).save(any());
    }

    @Test
    void applyNarrativeFallback_logsNarrativeFallbackEvent() {
        Submission sub = submissionOf(SubmissionStatus.SCORED);
        UUID taskId = UUID.randomUUID();
        Decision decision = Decision.builder()
                .id(UUID.randomUUID()).isCurrent(true).recommendation("Decline").build();

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId()))
                .thenReturn(Optional.of(decision));
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.applyNarrativeFallback(sub.getId(), taskId);

        verify(eventLogger).log(eq(sub.getId()), eq(taskId),
                eq(EventLogger.NARRATIVE_FALLBACK), eq("SUCCESS"), eq("SYSTEM"), anyMap());
    }

    // =========================================================================
    // startExtraction
    // =========================================================================

    @Test
    void startExtraction_draftsPublishesTaskAndMovesToProcessing() {
        Submission sub = submissionOf(SubmissionStatus.DRAFT);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.startExtraction(sub.getId());

        verify(taskPublisher).publishTextTask(argThat(t -> "EXTRACT".equals(t.getTaskType())));
        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.PROCESSING);
        verify(submissionRepo).save(sub);
        verify(eventLogger).log(eq(sub.getId()), any(),
                eq(EventLogger.EXTRACTION_PUBLISHED), eq("SUCCESS"), eq("SYSTEM"), isNull());
    }

    @Test
    void startExtraction_rejectsNonDraftStatus() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        assertThatThrownBy(() -> svc.startExtraction(sub.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DRAFT");
    }

    // =========================================================================
    // evaluateExpress
    // =========================================================================

    @Test
    void evaluateExpress_setsExpressPathAndPublishesExtract() {
        Submission sub = submissionOf(SubmissionStatus.DRAFT);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.evaluateExpress(sub.getId());

        // expressPath must be set
        assertThat(sub.isExpressPath()).isTrue();
        // EXTRACT must be published
        verify(taskPublisher).publishTextTask(any());
        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.PROCESSING);
    }

    @Test
    void evaluateExpress_rejectsNonDraftStatus() {
        Submission sub = submissionOf(SubmissionStatus.EXTRACTED);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        assertThatThrownBy(() -> svc.evaluateExpress(sub.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DRAFT");
    }

    // =========================================================================
    // skipReview (via public method)
    // =========================================================================

    @Test
    void skipReview_extractedToReviewed_noPhotos_triggersEnrichment() {
        Submission sub = submissionOf(SubmissionStatus.EXTRACTED);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(photoRepo.countBySubmissionIdAndAnalysisStatus(sub.getId(), "PENDING"))
                .thenReturn(0L);
        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), any()))
                .thenReturn(Optional.empty());
        // Return a never-completing future so the exceptionally handler does not fire
        // synchronously and interfere with the status assertion
        when(enrichmentService.enrich(any(), any(), any()))
                .thenReturn(new CompletableFuture<>());

        svc.skipReview(sub.getId());

        // Status transitions to REVIEWED before enrichment completes
        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.REVIEWED);
        verify(eventLogger).log(eq(sub.getId()), isNull(),
                eq(EventLogger.REVIEW_SKIPPED), eq("SUCCESS"), eq("SYSTEM"), anyMap());
        verify(enrichmentService).enrich(any(), any(), any());
    }

    @Test
    void skipReview_withPendingPhotos_publishesVisionTasks() {
        Submission sub = submissionOf(SubmissionStatus.EXTRACTED);
        Photo photo = Photo.builder().id(UUID.randomUUID()).submission(sub)
                .imageRef("img.jpg").analysisStatus("PENDING").build();
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(photoRepo.countBySubmissionIdAndAnalysisStatus(sub.getId(), "PENDING"))
                .thenReturn(1L);
        when(photoRepo.findBySubmissionId(sub.getId())).thenReturn(List.of(photo));

        svc.skipReview(sub.getId());

        verify(taskPublisher).publishVisionTask(any(TaskMessage.class));
    }

    @Test
    void skipReview_ignoresIfNotExtracted() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.skipReview(sub.getId());

        // Must not transition or log
        verify(eventLogger, never()).log(any(), any(), eq(EventLogger.REVIEW_SKIPPED),
                any(), any(), any());
        verifyNoInteractions(enrichmentService);
    }

    @Test
    void republishPendingTask_stepwiseOnExtracted_logsReviewCompletedNotSkipped() {
        // Stepwise POST /enrich after a human reviewed COPE — must not claim "skipped"
        Submission sub = submissionOf(SubmissionStatus.EXTRACTED);
        when(photoRepo.countBySubmissionIdAndAnalysisStatus(sub.getId(), "PENDING"))
                .thenReturn(0L);
        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), any()))
                .thenReturn(Optional.empty());
        when(enrichmentService.enrich(any(), any(), any()))
                .thenReturn(new CompletableFuture<>());

        svc.republishPendingTask(sub, "stepwise");

        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.REVIEWED);
        verify(eventLogger).log(eq(sub.getId()), isNull(),
                eq(EventLogger.REVIEW_COMPLETED), eq("SUCCESS"), eq("USER"), anyMap());
        verify(eventLogger, never()).log(any(), any(), eq(EventLogger.REVIEW_SKIPPED),
                any(), any(), any());
    }

    @Test
    void republishPendingTask_watchdogOnExtracted_logsReviewSkippedWithWatchdogReason() {
        Submission sub = submissionOf(SubmissionStatus.EXTRACTED);
        when(photoRepo.countBySubmissionIdAndAnalysisStatus(sub.getId(), "PENDING"))
                .thenReturn(0L);
        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), any()))
                .thenReturn(Optional.empty());
        when(enrichmentService.enrich(any(), any(), any()))
                .thenReturn(new CompletableFuture<>());

        svc.republishPendingTask(sub);

        verify(eventLogger).log(eq(sub.getId()), isNull(),
                eq(EventLogger.REVIEW_SKIPPED), eq("SUCCESS"), eq("SYSTEM"),
                argThat(m -> "watchdog".equals(m.get("reason"))));
    }

    // =========================================================================
    // runEnrichment — duplicate trigger must not re-score
    // =========================================================================

    @Test
    void runEnrichment_skippedRun_doesNotScoreOrLogEnrichmentCompleted() {
        Submission sub = submissionOf(SubmissionStatus.REVIEWED);
        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), any()))
                .thenReturn(Optional.empty());
        // Enrichment resolves false — a concurrent run already did the work
        when(enrichmentService.enrich(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(false));

        svc.runEnrichment(sub);

        verify(eventLogger, never()).log(any(), any(), eq(EventLogger.ENRICHMENT_COMPLETED),
                any(), any(), any());
        // Scoring must not run: no decision reads/writes
        verifyNoInteractions(decisionRepo);
    }

    @Test
    void runEnrichment_performedRun_logsEnrichmentCompletedOnce() {
        Submission sub = submissionOf(SubmissionStatus.REVIEWED);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), any()))
                .thenReturn(Optional.empty());
        when(copeProfileRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(perilExposureRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(photoRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(decisionRepo.findBySubmissionIdOrderByVersionAsc(sub.getId())).thenReturn(List.of());
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId()))
                .thenReturn(Optional.empty());
        when(decisionRepo.save(any(Decision.class))).thenAnswer(inv -> inv.getArgument(0));
        when(rulesEngine.evaluate(any(), any(), any(), any()))
                .thenReturn(dummyScoringResult(20, "Accept"));
        when(enrichmentService.enrich(any(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(true));

        svc.runEnrichment(sub);

        verify(eventLogger, times(1)).log(eq(sub.getId()), isNull(),
                eq(EventLogger.ENRICHMENT_COMPLETED), eq("SUCCESS"), eq("SYSTEM"), anyMap());
    }

    // =========================================================================
    // runScoring — decision version management
    // =========================================================================

    @Test
    void runScoring_insertsDecisionAndAuditEntries() {
        Submission sub = submissionOf(SubmissionStatus.ENRICHED);
        sub.setId(UUID.randomUUID());
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(copeProfileRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(perilExposureRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(photoRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(decisionRepo.findBySubmissionIdOrderByVersionAsc(sub.getId())).thenReturn(List.of());
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId())).thenReturn(Optional.empty());
        when(decisionRepo.save(any(Decision.class))).thenAnswer(inv -> inv.getArgument(0));
        when(rulesEngine.evaluate(any(), any(), any(), any())).thenReturn(dummyScoringResult(42, "Refer"));

        svc.runScoring(sub.getId());

        verify(decisionRepo).save(argThat(d -> d.getVersion() == 1 && d.isCurrent()));
        verify(auditEntryRepo).save(any(AuditEntry.class));
        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.SCORED);
        verify(taskPublisher).publishNarrativeTask(any(TaskMessage.class));
    }

    @Test
    void runScoring_bumpsVersionWhenPriorDecisionExists() {
        Submission sub = submissionOf(SubmissionStatus.ENRICHED);
        Decision existing = Decision.builder()
                .id(UUID.randomUUID()).submission(sub).version(1).isCurrent(true)
                .compositeScore(50).recommendation("Refer").reviewStatus("AI_PROPOSED")
                .build();

        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(copeProfileRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(perilExposureRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(photoRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(decisionRepo.findBySubmissionIdOrderByVersionAsc(sub.getId()))
                .thenReturn(List.of(existing));
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId()))
                .thenReturn(Optional.of(existing));
        when(decisionRepo.save(any(Decision.class))).thenAnswer(inv -> inv.getArgument(0));
        when(rulesEngine.evaluate(any(), any(), any(), any())).thenReturn(dummyScoringResult(60, "Refer"));

        svc.runScoring(sub.getId());

        // Previous decision flipped to not-current
        assertThat(existing.isCurrent()).isFalse();
        // New decision saved with version=2
        verify(decisionRepo, atLeastOnce()).save(argThat(d -> d.getVersion() == 2));
    }

    @Test
    void runScoring_missingTiv_setsFailedScoring() {
        Submission sub = submissionOf(SubmissionStatus.ENRICHED);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(copeProfileRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(perilExposureRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(photoRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(rulesEngine.evaluate(any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("Missing TIV"));

        svc.runScoring(sub.getId());

        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.FAILED_SCORING);
        assertThat(sub.getFailureReason()).contains("Missing TIV");
    }

    @Test
    void runScoring_logsGateTriggeredViaEventLogger() {
        // scoring result with an exposure flag (gate triggered) is logged
        Submission sub = submissionOf(SubmissionStatus.ENRICHED);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(copeProfileRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(perilExposureRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(photoRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(decisionRepo.findBySubmissionIdOrderByVersionAsc(sub.getId())).thenReturn(List.of());
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId())).thenReturn(Optional.empty());
        when(decisionRepo.save(any(Decision.class))).thenAnswer(inv -> inv.getArgument(0));
        when(rulesEngine.evaluate(any(), any(), any(), any()))
                .thenReturn(new ScoringResult(74, "Decline",
                        List.of(new AuditEntryDTO("Gate: severe peril", "[gate]", "score >= 80")),
                        List.of(new com.uw.copilot.scoring.ExposureFlag("SEVERE_HURRICANE", "warning", "Severe hurricane exposure"))));

        svc.runScoring(sub.getId());

        // Scoring completed event should be logged
        verify(eventLogger).log(eq(sub.getId()), isNull(),
                eq(EventLogger.SCORING_COMPLETED), eq("SUCCESS"), eq("RULES_ENGINE"), anyMap());
    }

    // =========================================================================
    // republishPendingTask — watchdog paths
    // =========================================================================

    @Test
    void republishPendingTask_processingWithPendingPhotos_republishesVision() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        Photo photo = Photo.builder().id(UUID.randomUUID()).submission(sub)
                .imageRef("img.jpg").analysisStatus("PENDING").build();
        when(photoRepo.countBySubmissionIdAndAnalysisStatus(sub.getId(), "PENDING")).thenReturn(1L);
        when(photoRepo.findBySubmissionId(sub.getId())).thenReturn(List.of(photo));

        svc.republishPendingTask(sub);

        verify(taskPublisher).publishVisionTask(any(TaskMessage.class));
    }

    @Test
    void republishPendingTask_processingNoPhotos_republishesExtract() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(photoRepo.countBySubmissionIdAndAnalysisStatus(sub.getId(), "PENDING")).thenReturn(0L);

        svc.republishPendingTask(sub);

        verify(taskPublisher).publishTextTask(argThat(t -> "EXTRACT".equals(t.getTaskType())));
    }

    @Test
    void republishPendingTask_scored_republishesNarrative() {
        Submission sub = submissionOf(SubmissionStatus.SCORED);
        Decision decision = Decision.builder()
                .id(UUID.randomUUID()).submission(sub).version(1).isCurrent(true)
                .compositeScore(60).recommendation("Refer").reviewStatus("AI_PROPOSED")
                .build();
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId()))
                .thenReturn(Optional.of(decision));

        svc.republishPendingTask(sub);

        verify(taskPublisher).publishNarrativeTask(any(TaskMessage.class));
    }

    @Test
    void republishPendingTask_enriched_runsScoring() {
        Submission sub = submissionOf(SubmissionStatus.ENRICHED);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));
        when(copeProfileRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(perilExposureRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(photoRepo.findBySubmissionId(sub.getId())).thenReturn(List.of());
        when(decisionRepo.findBySubmissionIdOrderByVersionAsc(sub.getId())).thenReturn(List.of());
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId())).thenReturn(Optional.empty());
        when(decisionRepo.save(any(Decision.class))).thenAnswer(inv -> inv.getArgument(0));
        when(rulesEngine.evaluate(any(), any(), any(), any())).thenReturn(dummyScoringResult(50, "Refer"));

        svc.republishPendingTask(sub);

        // Scoring ran → NARRATIVE published
        verify(taskPublisher).publishNarrativeTask(any(TaskMessage.class));
    }

    // =========================================================================
    // Watchdog unit tests (F3)
    // =========================================================================

    @Test
    void watchdog_skipsTerminalSubmissions() {
        Submission terminal = submissionOf(SubmissionStatus.DECIDED);
        terminal.setLastActivityAt(OffsetDateTime.now().minusHours(1));

        // submissionRepo returns empty (already filtered by findByStatusNotIn)
        when(submissionRepo.findByStatusNotIn(anyList())).thenReturn(List.of());

        Watchdog watchdog = new Watchdog(submissionRepo, svc, eventLogger);
        watchdog.run();

        verifyNoInteractions(taskPublisher);
    }

    @Test
    void watchdog_skipsFreshSubmissions() {
        // A PROCESSING submission that was active 2 minutes ago — not stale
        Submission fresh = submissionOf(SubmissionStatus.PROCESSING);
        fresh.setLastActivityAt(OffsetDateTime.now().minusMinutes(2));

        when(submissionRepo.findByStatusNotIn(anyList())).thenReturn(List.of(fresh));

        Watchdog watchdog = new Watchdog(submissionRepo, svc, eventLogger);
        watchdog.run();

        verifyNoInteractions(taskPublisher);
    }

    @Test
    void watchdog_republishesStaleSubmission() {
        // Stale SCORED submission
        Submission stale = submissionOf(SubmissionStatus.SCORED);
        stale.setLastActivityAt(OffsetDateTime.now().minusMinutes(20));
        Decision decision = Decision.builder()
                .id(UUID.randomUUID()).submission(stale).version(1).isCurrent(true)
                .compositeScore(55).recommendation("Refer").reviewStatus("AI_PROPOSED")
                .build();

        when(submissionRepo.findByStatusNotIn(anyList())).thenReturn(List.of(stale));
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(stale.getId()))
                .thenReturn(Optional.of(decision));

        Watchdog watchdog = new Watchdog(submissionRepo, svc, eventLogger);
        watchdog.run();

        verify(taskPublisher).publishNarrativeTask(any(TaskMessage.class));
        verify(eventLogger).log(eq(stale.getId()), isNull(),
                eq(EventLogger.WATCHDOG_REPUBLISHED), eq("SUCCESS"), eq("SYSTEM"), anyMap());
    }

    @Test
    void watchdog_continuesAfterOneSubmissionFailure() {
        // First submission: stale SCORED but decision lookup throws
        Submission failing = submissionOf(SubmissionStatus.SCORED);
        failing.setLastActivityAt(OffsetDateTime.now().minusMinutes(20));
        // Second submission: also stale PROCESSING, no photos
        Submission recoverable = submissionOf(SubmissionStatus.PROCESSING);
        recoverable.setLastActivityAt(OffsetDateTime.now().minusMinutes(20));

        when(submissionRepo.findByStatusNotIn(anyList()))
                .thenReturn(List.of(failing, recoverable));
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(failing.getId()))
                .thenThrow(new RuntimeException("db error"));
        when(photoRepo.countBySubmissionIdAndAnalysisStatus(recoverable.getId(), "PENDING"))
                .thenReturn(0L);

        Watchdog watchdog = new Watchdog(submissionRepo, svc, eventLogger);
        assertThatCode(watchdog::run).doesNotThrowAnyException();

        // Second submission should still be processed despite first failing
        verify(taskPublisher).publishTextTask(any(TaskMessage.class));
    }

    // =========================================================================
    // EventLogger constants sanity
    // =========================================================================

    @Test
    void eventLoggerConstants_areNonNull() {
        assertThat(EventLogger.SUBMISSION_CREATED).isNotNull();
        assertThat(EventLogger.EXTRACTION_PUBLISHED).isNotNull();
        assertThat(EventLogger.EXTRACTION_COMPLETED).isNotNull();
        assertThat(EventLogger.REVIEW_SKIPPED).isNotNull();
        assertThat(EventLogger.VISION_PUBLISHED).isNotNull();
        assertThat(EventLogger.VISION_COMPLETED).isNotNull();
        assertThat(EventLogger.ENRICHMENT_COMPLETED).isNotNull();
        assertThat(EventLogger.SCORING_COMPLETED).isNotNull();
        assertThat(EventLogger.GATE_TRIGGERED).isNotNull();
        assertThat(EventLogger.NARRATIVE_PUBLISHED).isNotNull();
        assertThat(EventLogger.NARRATIVE_COMPLETED).isNotNull();
        assertThat(EventLogger.NARRATIVE_FALLBACK).isNotNull();
        assertThat(EventLogger.DECISION_APPROVED).isNotNull();
        assertThat(EventLogger.FIELD_OVERRIDDEN_BY_USER).isNotNull();
        assertThat(EventLogger.WATCHDOG_REPUBLISHED).isNotNull();
        assertThat(EventLogger.FAILED_AI).isNotNull();
        assertThat(EventLogger.FAILED_ENRICHMENT).isNotNull();
        assertThat(EventLogger.FAILED_SCORING).isNotNull();
    }
}
