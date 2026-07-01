package com.uw.copilot.api;

import com.uw.copilot.common.EventLog;
import com.uw.copilot.common.EventLogRepository;
import com.uw.copilot.enrichment.PerilExposure;
import com.uw.copilot.enrichment.PerilExposureRepository;
import com.uw.copilot.submission.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for ExportService (G3).
 *
 * Covers:
 *   - Happy path: returns full export map with all sections populated
 *   - NOT_APPROVED guard: throws IllegalStateException when decision is AI_PROPOSED
 *   - NOT_APPROVED guard: throws when no current decision exists
 *   - Export map contains the correct keys and includes approver info
 */
class ExportServiceTest {

    private SubmissionRepository   submissionRepo;
    private CopeProfileRepository  copeProfileRepo;
    private DecisionRepository     decisionRepo;
    private AuditEntryRepository   auditEntryRepo;
    private PerilExposureRepository perilExposureRepo;
    private EventLogRepository     eventLogRepo;
    private ExportService          svc;

    @BeforeEach
    void setUp() {
        submissionRepo    = mock(SubmissionRepository.class);
        copeProfileRepo   = mock(CopeProfileRepository.class);
        decisionRepo      = mock(DecisionRepository.class);
        auditEntryRepo    = mock(AuditEntryRepository.class);
        perilExposureRepo = mock(PerilExposureRepository.class);
        eventLogRepo      = mock(EventLogRepository.class);
        svc = new ExportService(submissionRepo, copeProfileRepo, decisionRepo,
                auditEntryRepo, perilExposureRepo, eventLogRepo);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private Submission submission(UUID id) {
        Submission sub = new Submission();
        sub.setId(id);
        sub.setRawText("raw text for submission " + id);
        sub.setStatus(SubmissionStatus.APPROVED);
        sub.setLastActivityAt(OffsetDateTime.now());
        sub.setCreatedAt(OffsetDateTime.now().minusHours(2));
        sub.setUpdatedAt(OffsetDateTime.now().minusMinutes(5));
        return sub;
    }

    private Decision approvedDecision(UUID submissionId) {
        Submission sub = new Submission();
        sub.setId(submissionId);
        Decision d = new Decision();
        d.setId(UUID.randomUUID());
        d.setSubmission(sub);
        d.setVersion(1);
        d.setCurrent(true);
        d.setCompositeScore(78);
        d.setRecommendation("ACCEPT");
        d.setNarrative("This property presents low risk.");
        d.setNarrativeSource("ai");
        d.setPricingGuidance("Standard market rate.");
        d.setReviewStatus("HUMAN_APPROVED");
        d.setApprovedBy("UW_DEMO");
        d.setApprovedAt(OffsetDateTime.now().minusMinutes(10));
        d.setCreatedAt(OffsetDateTime.now().minusHours(1));
        return d;
    }

    private Decision aiProposedDecision(UUID submissionId) {
        Decision d = approvedDecision(submissionId);
        d.setReviewStatus("AI_PROPOSED");
        d.setApprovedBy(null);
        d.setApprovedAt(null);
        return d;
    }

    // ── Tests ─────────────────────────────────────────────────────────────────

    @Test
    void export_happyPath_returnsAllSections() {
        UUID subId = UUID.randomUUID();
        Decision decision = approvedDecision(subId);
        Submission sub = submission(subId);

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.of(decision));
        when(submissionRepo.findById(subId)).thenReturn(Optional.of(sub));
        when(copeProfileRepo.findBySubmissionId(subId)).thenReturn(List.of());
        when(perilExposureRepo.findBySubmissionId(subId)).thenReturn(List.of());
        when(auditEntryRepo.findByDecisionId(decision.getId())).thenReturn(List.of());
        when(eventLogRepo.findBySubmissionIdOrderByCreatedAtAsc(subId)).thenReturn(List.of());

        Map<String, Object> result = svc.export(subId);

        assertThat(result).containsKeys(
                "exportedAt", "submission", "copeProfile", "perils", "decision", "events");

        @SuppressWarnings("unchecked")
        Map<String, Object> decisionMap = (Map<String, Object>) result.get("decision");
        assertThat(decisionMap).containsEntry("reviewStatus", "HUMAN_APPROVED");
        assertThat(decisionMap).containsEntry("approvedBy", "UW_DEMO");
        assertThat(decisionMap).containsKey("auditTrail");
    }

    @Test
    void export_throwsWhenDecisionIsAiProposed() {
        UUID subId = UUID.randomUUID();
        Decision decision = aiProposedDecision(subId);

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.of(decision));

        assertThatThrownBy(() -> svc.export(subId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NOT_APPROVED");
    }

    @Test
    void export_throwsWhenNoCurrentDecision() {
        UUID subId = UUID.randomUUID();
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> svc.export(subId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NOT_APPROVED");
    }

    @Test
    void export_includesCopeProfileRows() {
        UUID subId = UUID.randomUUID();
        Decision decision = approvedDecision(subId);
        Submission sub = submission(subId);

        CopeProfile cp = new CopeProfile();
        cp.setId(UUID.randomUUID());
        cp.setFieldName("construction_type");
        cp.setValue("masonry");
        cp.setOverriddenByUser(true);
        cp.setUpdatedAt(OffsetDateTime.now());
        Submission subRef = new Submission();
        subRef.setId(subId);
        cp.setSubmission(subRef);

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.of(decision));
        when(submissionRepo.findById(subId)).thenReturn(Optional.of(sub));
        when(copeProfileRepo.findBySubmissionId(subId)).thenReturn(List.of(cp));
        when(perilExposureRepo.findBySubmissionId(subId)).thenReturn(List.of());
        when(auditEntryRepo.findByDecisionId(decision.getId())).thenReturn(List.of());
        when(eventLogRepo.findBySubmissionIdOrderByCreatedAtAsc(subId)).thenReturn(List.of());

        Map<String, Object> result = svc.export(subId);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> copeRows = (List<Map<String, Object>>) result.get("copeProfile");
        assertThat(copeRows).hasSize(1);
        assertThat(copeRows.get(0)).containsEntry("fieldName", "construction_type");
        assertThat(copeRows.get(0)).containsEntry("value", "masonry");
        assertThat(copeRows.get(0)).containsEntry("overriddenByUser", true);
    }

    @Test
    void export_includesPerilExposureRows() {
        UUID subId = UUID.randomUUID();
        Decision decision = approvedDecision(subId);
        Submission sub = submission(subId);

        Submission subRef = new Submission();
        subRef.setId(subId);
        PerilExposure pe = PerilExposure.builder()
                .id(UUID.randomUUID())
                .submission(subRef)
                .peril("flood")
                .severity("moderate")
                .score(65)
                .rationale("Zone AE")
                .isSecondary(false)
                .source("fema")
                .build();

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.of(decision));
        when(submissionRepo.findById(subId)).thenReturn(Optional.of(sub));
        when(copeProfileRepo.findBySubmissionId(subId)).thenReturn(List.of());
        when(perilExposureRepo.findBySubmissionId(subId)).thenReturn(List.of(pe));
        when(auditEntryRepo.findByDecisionId(decision.getId())).thenReturn(List.of());
        when(eventLogRepo.findBySubmissionIdOrderByCreatedAtAsc(subId)).thenReturn(List.of());

        Map<String, Object> result = svc.export(subId);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> perilRows = (List<Map<String, Object>>) result.get("perils");
        assertThat(perilRows).hasSize(1);
        assertThat(perilRows.get(0)).containsEntry("peril", "flood");
        assertThat(perilRows.get(0)).containsEntry("source", "fema");
    }

    @Test
    void export_includesEventTimeline() {
        UUID subId = UUID.randomUUID();
        Decision decision = approvedDecision(subId);
        Submission sub = submission(subId);

        Submission subRef = new Submission();
        subRef.setId(subId);
        EventLog ev = new EventLog();
        ev.setId(UUID.randomUUID());
        ev.setSubmission(subRef);
        ev.setEventType("DECISION_APPROVED");
        ev.setStatus("SUCCESS");
        ev.setActor("UNDERWRITER");
        ev.setCreatedAt(OffsetDateTime.now().minusMinutes(5));

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.of(decision));
        when(submissionRepo.findById(subId)).thenReturn(Optional.of(sub));
        when(copeProfileRepo.findBySubmissionId(subId)).thenReturn(List.of());
        when(perilExposureRepo.findBySubmissionId(subId)).thenReturn(List.of());
        when(auditEntryRepo.findByDecisionId(decision.getId())).thenReturn(List.of());
        when(eventLogRepo.findBySubmissionIdOrderByCreatedAtAsc(subId)).thenReturn(List.of(ev));

        Map<String, Object> result = svc.export(subId);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> events = (List<Map<String, Object>>) result.get("events");
        assertThat(events).hasSize(1);
        assertThat(events.get(0)).containsEntry("eventType", "DECISION_APPROVED");
        assertThat(events.get(0)).containsEntry("actor", "UNDERWRITER");
    }
}
