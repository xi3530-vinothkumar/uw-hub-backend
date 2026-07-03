package com.uw.copilot.submission;

import com.uw.copilot.api.dto.*;
import org.springframework.data.domain.Sort;
import com.uw.copilot.common.EventLog;
import com.uw.copilot.common.EventLogRepository;
import com.uw.copilot.common.EventLogger;
import com.uw.copilot.enrichment.PerilExposureRepository;
import com.uw.copilot.orchestration.OrchestrationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Primary implementation of {@link SubmissionService}.
 *
 * Owns submission creation and delegates state-machine transitions to
 * {@link OrchestrationService}.
 *
 * OrchestrationService is injected lazily to break the circular dependency:
 *   SubmissionServiceImpl → OrchestrationService (DlqListener path in B2)
 *   OrchestrationServiceImpl ← uses SubmissionRepository directly (no SubmissionService dep)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SubmissionServiceImpl implements SubmissionService {

    private final SubmissionRepository     submissionRepo;
    private final CopeProfileRepository    copeProfileRepo;
    private final DecisionRepository       decisionRepo;
    private final AuditEntryRepository     auditEntryRepo;
    private final EventLogRepository       eventLogRepo;
    private final EventLogger              eventLogger;
    private final PerilExposureRepository  perilExposureRepo;
    private final PhotoRepository          photoRepo;
    private final PhotoFindingRepository   photoFindingRepo;

    /**
     * Lazy to prevent circular dependency: OrchestrationServiceImpl injects
     * SubmissionRepository but does NOT inject SubmissionService, yet Spring
     * might still detect a proxy cycle. @Lazy is the safest guard.
     */
    @Lazy
    private final OrchestrationService orchestrationService;

    // =========================================================================
    // SubmissionService — create
    // =========================================================================

    @Override
    @Transactional
    public Submission create(String rawText) {
        Submission sub = Submission.builder()
                .rawText(rawText)
                .status(SubmissionStatus.DRAFT)
                .build();
        sub = submissionRepo.save(sub);

        eventLogger.log(sub.getId(), null, EventLogger.SUBMISSION_CREATED,
                "SUCCESS", "UNDERWRITER", null);

        log.info("SubmissionServiceImpl: created submission id={}", sub.getId());
        return sub;
    }

    // =========================================================================
    // SubmissionService — state machine delegates
    // =========================================================================

    @Override
    public void startExtraction(UUID submissionId) {
        requireExists(submissionId);
        orchestrationService.startExtraction(submissionId);
    }

    @Override
    public void evaluateExpress(UUID submissionId) {
        requireExists(submissionId);
        orchestrationService.evaluateExpress(submissionId);
    }

    @Override
    public void startEnrichment(UUID submissionId) {
        Submission sub = findOrThrow(submissionId);
        // Enrichment is triggered from REVIEWED state in the normal pipeline,
        // but the stepwise API allows kicking it off explicitly once REVIEWED.
        orchestrationService.republishPendingTask(sub, "stepwise");
    }

    @Override
    public void startScoring(UUID submissionId) {
        requireExists(submissionId);
        // The scoring step is normally triggered automatically after enrichment.
        // Surfacing it explicitly via the API is supported via republishPendingTask.
        Submission sub = findOrThrow(submissionId);
        orchestrationService.republishPendingTask(sub, "stepwise");
    }

    // =========================================================================
    // SubmissionService — queries
    // =========================================================================

    @Override
    @Transactional(readOnly = true)
    public SubmissionResponse getDetails(UUID submissionId) {
        Submission sub = findOrThrow(submissionId);

        List<CopeProfileDTO> copeProfile = copeProfileRepo
                .findBySubmissionId(submissionId)
                .stream()
                .map(CopeProfileDTO::from)
                .collect(Collectors.toList());

        DecisionDTO currentDecision = decisionRepo
                .findBySubmissionIdAndIsCurrentTrue(submissionId)
                .map(d -> {
                    List<AuditEntryResponseDTO> auditEntries = auditEntryRepo
                            .findByDecisionId(d.getId())
                            .stream()
                            .map(AuditEntryResponseDTO::from)
                            .collect(Collectors.toList());
                    return DecisionDTO.from(d, auditEntries);
                })
                .orElse(null);

        List<EventLogDTO> events = eventLogRepo
                .findBySubmissionIdOrderByCreatedAtAsc(submissionId)
                .stream()
                .map(EventLogDTO::from)
                .collect(Collectors.toList());

        List<PerilExposureDTO> perils = perilExposureRepo
                .findBySubmissionId(submissionId)
                .stream()
                .map(PerilExposureDTO::from)
                .collect(Collectors.toList());

        List<PhotoResultDTO> photos = photoRepo
                .findBySubmissionId(submissionId)
                .stream()
                .map(p -> PhotoResultDTO.from(p, photoFindingRepo.findByPhotoId(p.getId())))
                .collect(Collectors.toList());

        return SubmissionResponse.withEnrichment(sub, copeProfile, currentDecision, events, perils, photos);
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventLog> getEvents(UUID submissionId) {
        requireExists(submissionId);
        return eventLogRepo.findBySubmissionIdOrderByCreatedAtAsc(submissionId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SubmissionSummaryDTO> listAll() {
        List<Submission> submissions = submissionRepo.findAll(
                Sort.by(Sort.Direction.DESC, "createdAt"));
        return submissions.stream()
                .map(sub -> {
                    Decision current = decisionRepo
                            .findBySubmissionIdAndIsCurrentTrue(sub.getId())
                            .orElse(null);
                    return SubmissionSummaryDTO.from(sub, current);
                })
                .collect(Collectors.toList());
    }

    // =========================================================================
    // SubmissionService — markFailed (B2 compatibility)
    // =========================================================================

    @Override
    @Transactional
    public void markFailed(UUID submissionId, String failedStatus, String reason) {
        Submission sub = submissionRepo.findById(submissionId).orElse(null);
        if (sub == null) {
            log.warn("SubmissionServiceImpl.markFailed: submission not found id={}", submissionId);
            return;
        }

        SubmissionStatus status;
        try {
            status = SubmissionStatus.valueOf(failedStatus);
        } catch (IllegalArgumentException e) {
            log.warn("SubmissionServiceImpl.markFailed: unknown status '{}', defaulting to FAILED_AI",
                    failedStatus);
            status = SubmissionStatus.FAILED_AI;
        }

        sub.setStatus(status);
        sub.setFailureReason(reason);
        sub.setLastActivityAt(OffsetDateTime.now());
        submissionRepo.save(sub);

        eventLogger.log(submissionId, null, status.name(), "FAILURE", "SYSTEM",
                java.util.Map.of("reason", reason));

        log.error("SubmissionServiceImpl: submission {} marked {} — {}", submissionId, status, reason);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private Submission findOrThrow(UUID submissionId) {
        return submissionRepo.findById(submissionId)
                .orElseThrow(() -> new SubmissionNotFoundException(submissionId));
    }

    private void requireExists(UUID submissionId) {
        if (!submissionRepo.existsById(submissionId)) {
            throw new SubmissionNotFoundException(submissionId);
        }
    }
}
