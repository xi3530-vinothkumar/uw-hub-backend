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
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EventLogger {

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
