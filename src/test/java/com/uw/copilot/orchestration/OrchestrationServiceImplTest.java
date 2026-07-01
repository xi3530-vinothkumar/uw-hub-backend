package com.uw.copilot.orchestration;

import com.uw.copilot.common.EventLogger;
import com.uw.copilot.messaging.ResultMessage;
import com.uw.copilot.messaging.TaskPublisher;
import com.uw.copilot.submission.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for OrchestrationServiceImpl — C1 scope.
 *
 * Covers:
 *   handleExtractionResult
 *     - happy path: COPE rows upserted, status → EXTRACTED, event logged
 *     - failure result: status → FAILED_AI, failure reason set, event logged
 *     - null payload: status → FAILED_AI
 *     - overridden field skipped: user-overridden CopeProfile not clobbered
 *     - confidence and snippet mapped correctly
 *     - nested maps (confidences/source_snippets) not treated as COPE fields
 *     - unknown taskType: no crash, warning event logged
 *
 *   applyNarrativeFallback
 *     - decision with recommendation: template narrative substituted, source = "template-fallback"
 *     - no current decision: submission still advanced to DECIDED (no crash)
 *     - status set to DECIDED in both cases
 *     - event logged
 *
 *   stub methods throw UnsupportedOperationException
 */
class OrchestrationServiceImplTest {

    private SubmissionRepository    submissionRepo;
    private CopeProfileRepository   copeProfileRepo;
    private TaskPublisher           taskPublisher;
    private EventLogger             eventLogger;
    private PhotoRepository         photoRepo;
    private DecisionRepository      decisionRepo;
    private TaskResultRepository    taskResultRepo;
    private OrchestrationServiceImpl svc;

    @BeforeEach
    void setUp() {
        submissionRepo  = mock(SubmissionRepository.class);
        copeProfileRepo = mock(CopeProfileRepository.class);
        taskPublisher   = mock(TaskPublisher.class);
        eventLogger     = mock(EventLogger.class);
        photoRepo       = mock(PhotoRepository.class);
        decisionRepo    = mock(DecisionRepository.class);
        taskResultRepo  = mock(TaskResultRepository.class);

        svc = new OrchestrationServiceImpl(
                submissionRepo, copeProfileRepo, taskPublisher, eventLogger,
                photoRepo, decisionRepo, taskResultRepo);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private Submission submissionOf(SubmissionStatus status) {
        Submission sub = new Submission();
        sub.setId(UUID.randomUUID());
        sub.setRawText("some raw text");
        sub.setStatus(status);
        sub.setLastActivityAt(OffsetDateTime.now());
        return sub;
    }

    private ResultMessage extractSuccess(UUID submissionId, Map<String, Object> payload) {
        return ResultMessage.builder()
                .taskId(UUID.randomUUID())
                .submissionId(submissionId)
                .taskType("EXTRACT")
                .status("SUCCESS")
                .payload(payload)
                .build();
    }

    private ResultMessage extractFailure(UUID submissionId, String error) {
        return ResultMessage.builder()
                .taskId(UUID.randomUUID())
                .submissionId(submissionId)
                .taskType("EXTRACT")
                .status("FAILURE")
                .errorMessage(error)
                .build();
    }

    // -------------------------------------------------------------------------
    // handleResult — dispatch
    // -------------------------------------------------------------------------

    @Test
    void handleResult_throwsWhenSubmissionNotFound() {
        UUID missing = UUID.randomUUID();
        when(submissionRepo.findById(missing)).thenReturn(Optional.empty());

        ResultMessage msg = extractSuccess(missing, Map.of("address", "123 Main St"));
        assertThatThrownBy(() -> svc.handleResult(msg))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(missing.toString());
    }

    @Test
    void handleResult_unknownTaskType_logsWarningAndDoesNotThrow() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        ResultMessage msg = ResultMessage.builder()
                .taskId(UUID.randomUUID())
                .submissionId(sub.getId())
                .taskType("UNKNOWN_TYPE")
                .status("SUCCESS")
                .build();

        assertThatCode(() -> svc.handleResult(msg)).doesNotThrowAnyException();

        verify(eventLogger).log(
                eq(sub.getId()), any(), eq("UNKNOWN_TASK_TYPE"),
                eq("FAILURE"), eq("SYSTEM"), anyMap());
    }

    // -------------------------------------------------------------------------
    // handleExtractionResult — happy path
    // -------------------------------------------------------------------------

    @Test
    void handleResult_extraction_success_savesCopeRows() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("construction_type", "Frame");
        payload.put("year_built", "1985");
        payload.put("confidences", Map.of("construction_type", 0.92, "year_built", 0.85));
        payload.put("source_snippets", Map.of("construction_type", "frame construction"));

        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), anyString()))
                .thenReturn(Optional.empty());

        svc.handleResult(extractSuccess(sub.getId(), payload));

        // Two real COPE fields saved; the nested maps must not produce rows.
        verify(copeProfileRepo, times(2)).save(any(CopeProfile.class));
    }

    @Test
    void handleResult_extraction_success_advancesStatusToExtracted() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        Map<String, Object> payload = Map.of(
                "address", "100 Oak Ave",
                "confidences", Map.of("address", 0.99),
                "source_snippets", Map.of("address", "100 Oak Ave, Springfield")
        );

        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), anyString()))
                .thenReturn(Optional.empty());

        svc.handleResult(extractSuccess(sub.getId(), payload));

        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.EXTRACTED);
        verify(submissionRepo).save(sub);
    }

    @Test
    void handleResult_extraction_success_logsExtractionCompleted() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        UUID taskId = UUID.randomUUID();
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        Map<String, Object> payload = Map.of(
                "occupancy_type", "Office",
                "confidences", Map.of(),
                "source_snippets", Map.of()
        );

        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), anyString()))
                .thenReturn(Optional.empty());

        ResultMessage msg = ResultMessage.builder()
                .taskId(taskId)
                .submissionId(sub.getId())
                .taskType("EXTRACT")
                .status("SUCCESS")
                .payload(payload)
                .build();

        svc.handleResult(msg);

        verify(eventLogger).log(
                eq(sub.getId()), eq(taskId),
                eq("EXTRACTION_COMPLETED"), eq("SUCCESS"),
                eq("AI_WORKER"), anyMap());
    }

    @Test
    void handleResult_extraction_mapsConfidenceAndSnippet() {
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

        svc.handleResult(extractSuccess(sub.getId(), payload));

        assertThat(saved).hasSize(1);
        CopeProfile cp = saved.get(0);
        assertThat(cp.getValue()).isEqualTo("2500000");
        assertThat(cp.getConfidence()).isEqualByComparingTo(BigDecimal.valueOf(0.78));
        assertThat(cp.getSourceSnippet()).isEqualTo("TIV: $2.5M");
    }

    @Test
    void handleResult_extraction_missingConfidence_setsNull() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        Map<String, Object> payload = Map.of(
                "roof_age", "12",
                "confidences", Map.of(),   // no entry for roof_age
                "source_snippets", Map.of()
        );

        List<CopeProfile> saved = new ArrayList<>();
        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), anyString()))
                .thenReturn(Optional.empty());
        when(copeProfileRepo.save(any())).thenAnswer(inv -> {
            saved.add(inv.getArgument(0));
            return inv.getArgument(0);
        });

        svc.handleResult(extractSuccess(sub.getId(), payload));

        assertThat(saved).hasSize(1);
        assertThat(saved.get(0).getConfidence()).isNull();
    }

    @Test
    void handleResult_extraction_nestedMapsNotPersistedAsCopeFields() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        // Only one real field; "confidences" and "source_snippets" are nested
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sprinklers", "Full NFPA-13");
        payload.put("confidences", Map.of("sprinklers", 0.95));
        payload.put("source_snippets", Map.of("sprinklers", "full NFPA 13 system"));

        when(copeProfileRepo.findBySubmissionIdAndFieldName(any(), anyString()))
                .thenReturn(Optional.empty());

        svc.handleResult(extractSuccess(sub.getId(), payload));

        // Only 1 save call — not 3
        verify(copeProfileRepo, times(1)).save(any(CopeProfile.class));
    }

    // -------------------------------------------------------------------------
    // handleExtractionResult — overridden field protection
    // -------------------------------------------------------------------------

    @Test
    void handleResult_extraction_doesNotOverwriteUserOverriddenField() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        // Pre-existing CopeProfile that the user already overrode
        CopeProfile overridden = new CopeProfile();
        overridden.setId(UUID.randomUUID());
        overridden.setSubmission(sub);
        overridden.setFieldName("construction_type");
        overridden.setValue("Fire-Resistive");
        overridden.setOverriddenByUser(true);

        when(copeProfileRepo.findBySubmissionIdAndFieldName(sub.getId(), "construction_type"))
                .thenReturn(Optional.of(overridden));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("construction_type", "Frame");   // AI wants to change it
        payload.put("confidences", Map.of("construction_type", 0.80));
        payload.put("source_snippets", Map.of());

        svc.handleResult(extractSuccess(sub.getId(), payload));

        // The overridden row must NOT be saved with the AI's new value
        verify(copeProfileRepo, never()).save(overridden);
        assertThat(overridden.getValue()).isEqualTo("Fire-Resistive");
    }

    // -------------------------------------------------------------------------
    // handleExtractionResult — failure result
    // -------------------------------------------------------------------------

    @Test
    void handleResult_extraction_failure_setsFailedAiStatus() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.handleResult(extractFailure(sub.getId(), "Ollama timeout"));

        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.FAILED_AI);
        assertThat(sub.getFailureReason()).contains("Ollama timeout");
        verify(submissionRepo).save(sub);
        verify(copeProfileRepo, never()).save(any());
    }

    @Test
    void handleResult_extraction_failure_logsFailureEvent() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        UUID taskId = UUID.randomUUID();
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        ResultMessage msg = ResultMessage.builder()
                .taskId(taskId)
                .submissionId(sub.getId())
                .taskType("EXTRACT")
                .status("FAILURE")
                .errorMessage("Bad JSON")
                .build();

        svc.handleResult(msg);

        verify(eventLogger).log(
                eq(sub.getId()), eq(taskId),
                eq("FAILED_AI"), eq("FAILURE"),
                eq("SYSTEM"), anyMap());
    }

    @Test
    void handleResult_extraction_nullPayload_setsFailedAi() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        ResultMessage msg = ResultMessage.builder()
                .taskId(UUID.randomUUID())
                .submissionId(sub.getId())
                .taskType("EXTRACT")
                .status("SUCCESS")
                .payload(null)
                .build();

        svc.handleResult(msg);

        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.FAILED_AI);
    }

    // -------------------------------------------------------------------------
    // applyNarrativeFallback
    // -------------------------------------------------------------------------

    @Test
    void applyNarrativeFallback_setsTemplateNarrative() {
        Submission sub = submissionOf(SubmissionStatus.SCORED);
        UUID taskId = UUID.randomUUID();

        Decision decision = new Decision();
        decision.setId(UUID.randomUUID());
        decision.setRecommendation("Refer");
        decision.setCurrent(true);

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId()))
                .thenReturn(Optional.of(decision));
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.applyNarrativeFallback(sub.getId(), taskId);

        assertThat(decision.getNarrative()).contains("refer-level risk");
        assertThat(decision.getNarrativeSource()).isEqualTo("template-fallback");
        verify(decisionRepo).save(decision);
    }

    @Test
    void applyNarrativeFallback_advancesSubmissionToDecided() {
        Submission sub = submissionOf(SubmissionStatus.SCORED);
        UUID taskId = UUID.randomUUID();

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId()))
                .thenReturn(Optional.empty());
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.applyNarrativeFallback(sub.getId(), taskId);

        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.DECIDED);
        verify(submissionRepo).save(sub);
    }

    @Test
    void applyNarrativeFallback_noCurrentDecision_doesNotCrash() {
        Submission sub = submissionOf(SubmissionStatus.SCORED);
        UUID taskId = UUID.randomUUID();

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId()))
                .thenReturn(Optional.empty());
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        assertThatCode(() -> svc.applyNarrativeFallback(sub.getId(), taskId))
                .doesNotThrowAnyException();
        verify(decisionRepo, never()).save(any());
    }

    @Test
    void applyNarrativeFallback_logsNarrativeFallbackEvent() {
        Submission sub = submissionOf(SubmissionStatus.SCORED);
        UUID taskId = UUID.randomUUID();

        Decision decision = new Decision();
        decision.setId(UUID.randomUUID());
        decision.setRecommendation("Decline");
        decision.setCurrent(true);

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId()))
                .thenReturn(Optional.of(decision));
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.applyNarrativeFallback(sub.getId(), taskId);

        verify(eventLogger).log(
                eq(sub.getId()), eq(taskId),
                eq("NARRATIVE_FALLBACK"), eq("SUCCESS"),
                eq("SYSTEM"), anyMap());
    }

    // -------------------------------------------------------------------------
    // Invariant: narrative fallback MUST NOT produce FAILED_AI
    // -------------------------------------------------------------------------

    @Test
    void applyNarrativeFallback_neverSetsFailedAi() {
        Submission sub = submissionOf(SubmissionStatus.SCORED);
        UUID taskId = UUID.randomUUID();

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(sub.getId()))
                .thenReturn(Optional.empty());
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        svc.applyNarrativeFallback(sub.getId(), taskId);

        assertThat(sub.getStatus()).isNotEqualTo(SubmissionStatus.FAILED_AI);
    }

    // -------------------------------------------------------------------------
    // Stub methods throw UnsupportedOperationException
    // -------------------------------------------------------------------------

    @Test
    void handleVisionResult_throwsUnsupported() {
        Submission sub = submissionOf(SubmissionStatus.PROCESSING);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        ResultMessage msg = ResultMessage.builder()
                .taskId(UUID.randomUUID())
                .submissionId(sub.getId())
                .taskType("VISION")
                .status("SUCCESS")
                .payload(Map.of())
                .build();

        assertThatThrownBy(() -> svc.handleResult(msg))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("F1");
    }

    @Test
    void handleNarrativeResult_throwsUnsupported() {
        Submission sub = submissionOf(SubmissionStatus.SCORED);
        when(submissionRepo.findById(sub.getId())).thenReturn(Optional.of(sub));

        ResultMessage msg = ResultMessage.builder()
                .taskId(UUID.randomUUID())
                .submissionId(sub.getId())
                .taskType("NARRATIVE")
                .status("SUCCESS")
                .payload(Map.of("narrative", "Some text."))
                .build();

        assertThatThrownBy(() -> svc.handleResult(msg))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("F1");
    }

    @Test
    void publishSubmissionExtract_throwsUnsupported() {
        assertThatThrownBy(() -> svc.publishSubmissionExtract(UUID.randomUUID()))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void runEnrichmentAndScore_throwsUnsupported() {
        assertThatThrownBy(() -> svc.runEnrichmentAndScore(UUID.randomUUID()))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
