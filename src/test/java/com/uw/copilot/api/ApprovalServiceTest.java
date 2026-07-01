package com.uw.copilot.api;

import com.uw.copilot.common.EventLogger;
import com.uw.copilot.submission.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for ApprovalService (G3).
 *
 * Covers:
 *   - Happy path: decision → HUMAN_APPROVED, submission → APPROVED, event logged
 *   - Idempotency: approving an already-approved decision is a no-op
 *   - No current decision: IllegalStateException thrown
 *   - approvedBy and approvedAt are persisted on the decision
 */
class ApprovalServiceTest {

    private DecisionRepository   decisionRepo;
    private SubmissionRepository submissionRepo;
    private EventLogger          eventLogger;
    private ApprovalService      svc;

    @BeforeEach
    void setUp() {
        decisionRepo   = mock(DecisionRepository.class);
        submissionRepo = mock(SubmissionRepository.class);
        eventLogger    = mock(EventLogger.class);
        svc = new ApprovalService(decisionRepo, submissionRepo, eventLogger);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private Decision aiProposedDecision(UUID submissionId) {
        Submission sub = new Submission();
        sub.setId(submissionId);
        Decision d = new Decision();
        d.setId(UUID.randomUUID());
        d.setSubmission(sub);
        d.setVersion(1);
        d.setCurrent(true);
        d.setCompositeScore(80);
        d.setRecommendation("ACCEPT");
        d.setReviewStatus("AI_PROPOSED");
        return d;
    }

    private Submission submissionOf(UUID id, SubmissionStatus status) {
        Submission sub = new Submission();
        sub.setId(id);
        sub.setStatus(status);
        sub.setLastActivityAt(OffsetDateTime.now());
        return sub;
    }

    // ── Tests ─────────────────────────────────────────────────────────────────

    @Test
    void approve_happyPath_setsHumanApprovedAndAdvancesSubmission() {
        UUID subId = UUID.randomUUID();
        Decision decision = aiProposedDecision(subId);
        Submission sub = submissionOf(subId, SubmissionStatus.DECIDED);

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.of(decision));
        when(submissionRepo.findById(subId)).thenReturn(Optional.of(sub));

        svc.approve(subId, "UW_DEMO");

        assertThat(decision.getReviewStatus()).isEqualTo("HUMAN_APPROVED");
        assertThat(decision.getApprovedBy()).isEqualTo("UW_DEMO");
        assertThat(decision.getApprovedAt()).isNotNull();
        assertThat(decision.getApprovedAt()).isBeforeOrEqualTo(OffsetDateTime.now());

        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.APPROVED);

        verify(decisionRepo).save(decision);
        verify(submissionRepo).save(sub);
        verify(eventLogger).log(eq(subId), isNull(),
                eq(EventLogger.DECISION_APPROVED),
                eq("SUCCESS"), eq("UNDERWRITER"), anyMap());
    }

    @Test
    void approve_idempotent_alreadyApproved_doesNothing() {
        UUID subId = UUID.randomUUID();
        Decision decision = aiProposedDecision(subId);
        decision.setReviewStatus("HUMAN_APPROVED");
        decision.setApprovedBy("first-approver");
        decision.setApprovedAt(OffsetDateTime.now().minusHours(1));

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.of(decision));

        // Should return cleanly without side effects
        assertThatCode(() -> svc.approve(subId, "second-approver"))
                .doesNotThrowAnyException();

        // approvedBy must NOT be overwritten
        assertThat(decision.getApprovedBy()).isEqualTo("first-approver");

        verify(decisionRepo, never()).save(any());
        verify(submissionRepo, never()).save(any());
        verifyNoInteractions(eventLogger);
    }

    @Test
    void approve_throwsWhenNoCurrentDecision() {
        UUID subId = UUID.randomUUID();
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> svc.approve(subId, "UW_DEMO"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No current decision")
                .hasMessageContaining(subId.toString());
    }

    @Test
    void approve_throwsWhenSubmissionNotFound() {
        UUID subId = UUID.randomUUID();
        Decision decision = aiProposedDecision(subId);

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.of(decision));
        when(submissionRepo.findById(subId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> svc.approve(subId, "UW_DEMO"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Submission not found");
    }

    @Test
    void approve_approvedAt_isSetToNow() {
        UUID subId = UUID.randomUUID();
        Decision decision = aiProposedDecision(subId);
        Submission sub = submissionOf(subId, SubmissionStatus.DECIDED);

        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.of(decision));
        when(submissionRepo.findById(subId)).thenReturn(Optional.of(sub));

        OffsetDateTime before = OffsetDateTime.now().minusSeconds(1);
        svc.approve(subId, "test-approver");
        OffsetDateTime after  = OffsetDateTime.now().plusSeconds(1);

        assertThat(decision.getApprovedAt())
                .isAfterOrEqualTo(before)
                .isBeforeOrEqualTo(after);
    }
}
