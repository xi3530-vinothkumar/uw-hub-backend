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
 * Unit tests for ProfileOverrideService (G2 + E3).
 *
 * Covers:
 *   - Happy path: field value updated, overriddenByUser set, event logged
 *   - Unknown field: IllegalArgumentException thrown
 *   - E3: if a current decision exists it is superseded and submission reverts to REVIEWED
 *   - E3: if no current decision, submission status is not touched
 *   - Idempotency: overriding an already-overridden field works without error
 */
class ProfileOverrideServiceTest {

    private CopeProfileRepository copeProfileRepo;
    private DecisionRepository    decisionRepo;
    private SubmissionRepository  submissionRepo;
    private EventLogger           eventLogger;
    private ProfileOverrideService svc;

    @BeforeEach
    void setUp() {
        copeProfileRepo = mock(CopeProfileRepository.class);
        decisionRepo    = mock(DecisionRepository.class);
        submissionRepo  = mock(SubmissionRepository.class);
        eventLogger     = mock(EventLogger.class);
        svc = new ProfileOverrideService(copeProfileRepo, decisionRepo, submissionRepo, eventLogger);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private CopeProfile copeProfile(UUID submissionId, String fieldName) {
        CopeProfile cp = new CopeProfile();
        cp.setId(UUID.randomUUID());
        cp.setFieldName(fieldName);
        cp.setValue("original");
        cp.setOverriddenByUser(false);
        cp.setUpdatedAt(OffsetDateTime.now());
        Submission sub = new Submission();
        sub.setId(submissionId);
        cp.setSubmission(sub);
        return cp;
    }

    private Submission submissionOf(UUID id, SubmissionStatus status) {
        Submission sub = new Submission();
        sub.setId(id);
        sub.setStatus(status);
        sub.setLastActivityAt(OffsetDateTime.now());
        return sub;
    }

    private Decision currentDecision(UUID submissionId) {
        Submission sub = new Submission();
        sub.setId(submissionId);
        Decision d = new Decision();
        d.setId(UUID.randomUUID());
        d.setSubmission(sub);
        d.setVersion(1);
        d.setCurrent(true);
        d.setCompositeScore(72);
        d.setRecommendation("ACCEPT");
        d.setReviewStatus("AI_PROPOSED");
        return d;
    }

    // ── Tests ─────────────────────────────────────────────────────────────────

    @Test
    void override_updatesFieldAndLogsEvent_noExistingDecision() {
        UUID subId = UUID.randomUUID();
        CopeProfile cp = copeProfile(subId, "construction_type");

        when(copeProfileRepo.findBySubmissionIdAndFieldName(subId, "construction_type"))
                .thenReturn(Optional.of(cp));
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.empty());

        svc.override(subId, "construction_type", "masonry");

        assertThat(cp.getValue()).isEqualTo("masonry");
        assertThat(cp.isOverriddenByUser()).isTrue();
        verify(copeProfileRepo).save(cp);
        verify(eventLogger).log(eq(subId), isNull(),
                eq(EventLogger.FIELD_OVERRIDDEN_BY_USER),
                eq("SUCCESS"), eq("UNDERWRITER"), anyMap());
        // No decision to supersede — submission repo should not be called
        verifyNoInteractions(submissionRepo);
    }

    @Test
    void override_throwsWhenFieldNotFound() {
        UUID subId = UUID.randomUUID();
        when(copeProfileRepo.findBySubmissionIdAndFieldName(subId, "unknown_field"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> svc.override(subId, "unknown_field", "value"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown_field")
                .hasMessageContaining(subId.toString());
    }

    @Test
    void override_supersedesToCurrentDecisionAndRevertsToReviewed() {
        UUID subId = UUID.randomUUID();
        CopeProfile cp = copeProfile(subId, "year_built");
        Decision decision = currentDecision(subId);
        Submission sub = submissionOf(subId, SubmissionStatus.DECIDED);

        when(copeProfileRepo.findBySubmissionIdAndFieldName(subId, "year_built"))
                .thenReturn(Optional.of(cp));
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.of(decision));
        when(submissionRepo.findById(subId)).thenReturn(Optional.of(sub));

        svc.override(subId, "year_built", "1995");

        // Decision superseded
        assertThat(decision.isCurrent()).isFalse();
        verify(decisionRepo).save(decision);

        // Submission reverted to REVIEWED
        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.REVIEWED);
        verify(submissionRepo).save(sub);

        // Both events logged: FIELD_OVERRIDDEN + DECISION_SUPERSEDED
        verify(eventLogger).log(eq(subId), isNull(),
                eq(EventLogger.FIELD_OVERRIDDEN_BY_USER),
                eq("SUCCESS"), eq("UNDERWRITER"), anyMap());
        verify(eventLogger).log(eq(subId), isNull(),
                eq(EventLogger.DECISION_SUPERSEDED_BY_OVERRIDE),
                eq("SUCCESS"), eq("UNDERWRITER"), anyMap());
    }

    @Test
    void override_worksOnAlreadyOverriddenField() {
        UUID subId = UUID.randomUUID();
        CopeProfile cp = copeProfile(subId, "occupancy_type");
        cp.setOverriddenByUser(true);
        cp.setValue("retail");

        when(copeProfileRepo.findBySubmissionIdAndFieldName(subId, "occupancy_type"))
                .thenReturn(Optional.of(cp));
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.empty());

        // Should succeed without error
        assertThatCode(() -> svc.override(subId, "occupancy_type", "office"))
                .doesNotThrowAnyException();

        assertThat(cp.getValue()).isEqualTo("office");
        assertThat(cp.isOverriddenByUser()).isTrue();
    }

    @Test
    void override_supersededOnApprovedDecision_revertsFromApproved() {
        UUID subId = UUID.randomUUID();
        CopeProfile cp = copeProfile(subId, "total_insured_value");
        Decision decision = currentDecision(subId);
        decision.setReviewStatus("HUMAN_APPROVED");
        Submission sub = submissionOf(subId, SubmissionStatus.APPROVED);

        when(copeProfileRepo.findBySubmissionIdAndFieldName(subId, "total_insured_value"))
                .thenReturn(Optional.of(cp));
        when(decisionRepo.findBySubmissionIdAndIsCurrentTrue(subId))
                .thenReturn(Optional.of(decision));
        when(submissionRepo.findById(subId)).thenReturn(Optional.of(sub));

        svc.override(subId, "total_insured_value", "5000000");

        assertThat(decision.isCurrent()).isFalse();
        assertThat(sub.getStatus()).isEqualTo(SubmissionStatus.REVIEWED);
    }
}
