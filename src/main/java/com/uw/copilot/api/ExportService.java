package com.uw.copilot.api;

import com.uw.copilot.common.EventLog;
import com.uw.copilot.common.EventLogRepository;
import com.uw.copilot.enrichment.PerilExposure;
import com.uw.copilot.enrichment.PerilExposureRepository;
import com.uw.copilot.submission.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * G3 — Export service.
 *
 * Assembles the full underwriting summary for download.
 * Export is gated on the current decision being HUMAN_APPROVED; a 409 is
 * returned if the decision is still AI_PROPOSED (enforced in the controller).
 *
 * Export contents per HLD §7:
 *   - Submission metadata
 *   - Final COPE profile (all fields, overrides flagged)
 *   - Peril exposures with sources
 *   - Current decision (score, band, recommendation, narrative, pricing, exposure flags)
 *   - Audit trail (per-factor entries)
 *   - Full event timeline
 *   - Approver + approval timestamp
 *
 * Returns a {@code Map<String, Object>} which the controller serializes as JSON.
 * The {@code Content-Disposition} header for the download is set by the controller.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExportService {

    private final SubmissionRepository  submissionRepo;
    private final CopeProfileRepository copeProfileRepo;
    private final DecisionRepository    decisionRepo;
    private final AuditEntryRepository  auditEntryRepo;
    private final PerilExposureRepository perilExposureRepo;
    private final EventLogRepository    eventLogRepo;

    /**
     * Build the export payload for a submission.
     *
     * @param submissionId target submission
     * @return comprehensive export map (serialized to JSON by the controller)
     * @throws IllegalStateException with message containing "NOT_APPROVED" when the
     *         current decision is not HUMAN_APPROVED — the controller maps this to 409.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> export(UUID submissionId) {

        // Guard: must have a current decision that is HUMAN_APPROVED
        Decision decision = decisionRepo
                .findBySubmissionIdAndIsCurrentTrue(submissionId)
                .orElseThrow(() -> new IllegalStateException(
                        "NOT_APPROVED: no current decision for submission " + submissionId));

        if (!"HUMAN_APPROVED".equals(decision.getReviewStatus())) {
            throw new IllegalStateException(
                    "NOT_APPROVED: current decision for submission " + submissionId
                    + " is " + decision.getReviewStatus() + " — approve before exporting");
        }

        Submission sub = submissionRepo.findById(submissionId)
                .orElseThrow(() -> new IllegalStateException(
                        "Submission not found: " + submissionId));

        // COPE profile
        List<Map<String, Object>> copeRows = copeProfileRepo
                .findBySubmissionId(submissionId)
                .stream()
                .map(cp -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("fieldName",        cp.getFieldName());
                    row.put("value",            cp.getValue());
                    row.put("confidence",       cp.getConfidence());
                    row.put("sourceSnippet",    cp.getSourceSnippet());
                    row.put("overriddenByUser", cp.isOverriddenByUser());
                    row.put("updatedAt",        cp.getUpdatedAt());
                    return row;
                })
                .collect(Collectors.toList());

        // Peril exposures
        List<Map<String, Object>> perilRows = perilExposureRepo
                .findBySubmissionId(submissionId)
                .stream()
                .map(pe -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("peril",       pe.getPeril());
                    row.put("severity",    pe.getSeverity());
                    row.put("score",       pe.getScore());
                    row.put("rationale",   pe.getRationale());
                    row.put("isSecondary", pe.isSecondary());
                    row.put("source",      pe.getSource());
                    return row;
                })
                .collect(Collectors.toList());

        // Audit trail for the current decision
        List<Map<String, Object>> auditRows = auditEntryRepo
                .findByDecisionId(decision.getId())
                .stream()
                .map(ae -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("factor",      ae.getFactor());
                    row.put("impact",      ae.getImpact());
                    row.put("explanation", ae.getExplanation());
                    return row;
                })
                .collect(Collectors.toList());

        // Event timeline (full, ordered)
        List<Map<String, Object>> eventRows = eventLogRepo
                .findBySubmissionIdOrderByCreatedAtAsc(submissionId)
                .stream()
                .map(ev -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("eventType", ev.getEventType());
                    row.put("status",    ev.getStatus());
                    row.put("actor",     ev.getActor());
                    row.put("detail",    ev.getDetail());
                    row.put("createdAt", ev.getCreatedAt());
                    return row;
                })
                .collect(Collectors.toList());

        // Decision summary
        Map<String, Object> decisionMap = new LinkedHashMap<>();
        decisionMap.put("id",              decision.getId());
        decisionMap.put("version",         decision.getVersion());
        decisionMap.put("compositeScore",  decision.getCompositeScore());
        decisionMap.put("recommendation",  decision.getRecommendation());
        decisionMap.put("narrative",       decision.getNarrative());
        decisionMap.put("narrativeSource", decision.getNarrativeSource());
        decisionMap.put("pricingGuidance", decision.getPricingGuidance());
        decisionMap.put("exposureFlags",   decision.getExposureFlags());
        decisionMap.put("reviewStatus",    decision.getReviewStatus());
        decisionMap.put("approvedBy",      decision.getApprovedBy());
        decisionMap.put("approvedAt",      decision.getApprovedAt());
        decisionMap.put("createdAt",       decision.getCreatedAt());
        decisionMap.put("auditTrail",      auditRows);

        // Submission summary
        Map<String, Object> submissionMap = new LinkedHashMap<>();
        submissionMap.put("id",             sub.getId());
        submissionMap.put("status",         sub.getStatus());
        submissionMap.put("createdAt",      sub.getCreatedAt());
        submissionMap.put("updatedAt",      sub.getUpdatedAt());
        submissionMap.put("lastActivityAt", sub.getLastActivityAt());

        // Final export envelope
        Map<String, Object> export = new LinkedHashMap<>();
        export.put("exportedAt",  OffsetDateTime.now());
        export.put("submission",  submissionMap);
        export.put("copeProfile", copeRows);
        export.put("perils",      perilRows);
        export.put("decision",    decisionMap);
        export.put("events",      eventRows);

        log.info("ExportService: exported submissionId={} approvedBy={}", submissionId, decision.getApprovedBy());
        return export;
    }
}
