package com.uw.copilot.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.uw.copilot.submission.Submission;
import com.uw.copilot.submission.SubmissionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * Appends rows to event_logs. Must never throw — event logging must not block
 * or fail the pipeline (CLAUDE.md invariant #6).
 *
 * All exceptions are caught and logged at WARN level only.
 *
 * Event type constants here are the canonical set for the pipeline (HLD §17).
 * Pass them as the {@code eventType} argument to {@link #log}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EventLogger {

    // ── Event type constants (HLD §17) ────────────────────────────────────────
    public static final String SUBMISSION_CREATED         = "SUBMISSION_CREATED";
    public static final String EXTRACTION_PUBLISHED       = "EXTRACTION_PUBLISHED";
    public static final String EXTRACTION_COMPLETED       = "EXTRACTION_COMPLETED";
    public static final String REVIEW_SKIPPED             = "REVIEW_SKIPPED";
    public static final String REVIEW_COMPLETED           = "REVIEW_COMPLETED";
    public static final String RESULT_RECEIVED            = "RESULT_RECEIVED";
    public static final String VISION_PUBLISHED           = "VISION_PUBLISHED";
    public static final String VISION_COMPLETED           = "VISION_COMPLETED";
    public static final String ENRICHMENT_COMPLETED       = "ENRICHMENT_COMPLETED";
    public static final String SCORING_COMPLETED          = "SCORING_COMPLETED";
    public static final String GATE_TRIGGERED             = "GATE_TRIGGERED";
    public static final String NARRATIVE_PUBLISHED        = "NARRATIVE_PUBLISHED";
    public static final String NARRATIVE_COMPLETED        = "NARRATIVE_COMPLETED";
    public static final String NARRATIVE_FALLBACK         = "NARRATIVE_FALLBACK";
    public static final String DECISION_APPROVED                = "DECISION_APPROVED";
    public static final String DECISION_SUPERSEDED_BY_OVERRIDE = "DECISION_SUPERSEDED_BY_OVERRIDE";
    public static final String FIELD_OVERRIDDEN_BY_USER        = "FIELD_OVERRIDDEN_BY_USER";
    public static final String WATCHDOG_REPUBLISHED       = "WATCHDOG_REPUBLISHED";
    public static final String FAILED_AI                  = "FAILED_AI";
    public static final String FAILED_ENRICHMENT          = "FAILED_ENRICHMENT";
    public static final String FAILED_SCORING             = "FAILED_SCORING";

    private final EventLogRepository eventLogRepository;
    private final SubmissionRepository submissionRepository;
    private final ObjectMapper objectMapper;

    /**
     * Append an event log entry.
     *
     * @param submissionId owning submission
     * @param taskId       associated task (may be null)
     * @param eventType    e.g. "EXTRACT_COMPLETED", "VISION_COMPLETED", "NARRATIVE_COMPLETED"
     * @param status       e.g. "SUCCESS", "FAILURE"
     * @param actor        e.g. "SYSTEM", "UNDERWRITER"
     * @param detail       arbitrary key/value detail serialized as JSONB
     */
    public void log(UUID submissionId,
                    UUID taskId,
                    String eventType,
                    String status,
                    String actor,
                    Map<String, Object> detail) {
        try {
            Submission submission = submissionRepository.getReferenceById(submissionId);

            String detailJson = null;
            if (detail != null && !detail.isEmpty()) {
                try {
                    detailJson = objectMapper.writeValueAsString(detail);
                } catch (JsonProcessingException e) {
                    log.warn("EventLogger: could not serialize detail for event {} submission={}: {}",
                            eventType, submissionId, e.getMessage());
                    detailJson = "{\"error\":\"serialization_failed\"}";
                }
            }

            EventLog entry = EventLog.builder()
                    .submission(submission)
                    .taskId(taskId)
                    .eventType(eventType)
                    .status(status)
                    .actor(actor)
                    .detail(detailJson)
                    .build();

            eventLogRepository.save(entry);

        } catch (Exception e) {
            // Never propagate — event logging must not disrupt the pipeline.
            log.warn("EventLogger: failed to persist event {} for submission={}: {}",
                    eventType, submissionId, e.getMessage());
        }
    }
}
