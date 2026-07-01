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

import static com.uw.copilot.common.EventLogger.*;

/**
 * G2 — Profile override service.
 *
 * Allows an underwriter to correct an extracted COPE field.
 * The field is marked {@code overridden_by_user=true} so subsequent AI
 * re-extraction never overwrites it.
 *
 * E3 — Decision versioning on override.
 * If a current decision already exists when an override arrives, that decision
 * is superseded (is_current flipped to false) and the submission is returned to
 * REVIEWED so the pipeline can re-score (new version v+1) on the next
 * POST /score or /evaluate call.
 *
 * See: docs/HLD.md §7, §9 (state machine override row).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProfileOverrideService {

    private final CopeProfileRepository copeProfileRepo;
    private final DecisionRepository    decisionRepo;
    private final SubmissionRepository  submissionRepo;
    private final EventLogger           eventLogger;

    /**
     * Override a single COPE field by name.
     *
     * @param submissionId target submission
     * @param fieldName    COPE field to update (e.g. "construction_type")
     * @param value        new value supplied by the underwriter
     * @throws jakarta.persistence.EntityNotFoundException if no COPE row exists for
     *         this (submissionId, fieldName) pair — the field must have been extracted first.
     */
    @Transactional
    public void override(UUID submissionId, String fieldName, String value) {

        // 1. Update the COPE profile row
        CopeProfile cp = copeProfileRepo
                .findBySubmissionIdAndFieldName(submissionId, fieldName)
                .orElseThrow(() -> new IllegalArgumentException(
                        "No COPE field '" + fieldName + "' found for submission " + submissionId));

        cp.setValue(value);
        cp.setOverriddenByUser(true);
        cp.setUpdatedAt(OffsetDateTime.now());
        copeProfileRepo.save(cp);

        log.info("ProfileOverrideService: field={} overridden for submissionId={}", fieldName, submissionId);

        // 2. Log the override event
        eventLogger.log(submissionId, null,
                FIELD_OVERRIDDEN_BY_USER,
                "SUCCESS",
                "UNDERWRITER",
                Map.of("field", fieldName, "newValue", value != null ? value : ""));

        // 3. E3: if a current decision exists, supersede it and revert to REVIEWED for re-score
        decisionRepo.findBySubmissionIdAndIsCurrentTrue(submissionId).ifPresent(d -> {
            d.setCurrent(false);
            decisionRepo.save(d);

            log.info("ProfileOverrideService: superseded decision v{} for submissionId={}",
                    d.getVersion(), submissionId);

            eventLogger.log(submissionId, null,
                    DECISION_SUPERSEDED_BY_OVERRIDE,
                    "SUCCESS",
                    "UNDERWRITER",
                    Map.of("supersededDecisionId", d.getId().toString(),
                           "supersededVersion",    String.valueOf(d.getVersion()),
                           "field",                fieldName));

            // Revert submission to REVIEWED so the orchestrator can re-score
            Submission sub = submissionRepo.findById(submissionId)
                    .orElseThrow(() -> new IllegalStateException(
                            "Submission not found: " + submissionId));
            sub.setStatus(SubmissionStatus.REVIEWED);
            sub.setLastActivityAt(OffsetDateTime.now());
            submissionRepo.save(sub);
        });
    }
}
