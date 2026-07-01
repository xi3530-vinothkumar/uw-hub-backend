package com.uw.copilot.messaging;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;
import java.util.UUID;

/**
 * Result message published by the Python AI worker and consumed by ResultListener.
 * See docs/LLD.md §3 for the message contract.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ResultMessage {

    /** Matches the taskId from the originating TaskMessage. */
    private UUID taskId;

    /** Owning submission. */
    private UUID submissionId;

    /** Logical task type: EXTRACT, VISION, or NARRATIVE. */
    private String taskType;

    /** Outcome: SUCCESS or FAILURE. */
    private String status;

    /**
     * Task-type-specific result payload.
     * EXTRACT:   parsed COPE fields as key/value
     * VISION:    condition_score, summary, findings list
     * NARRATIVE: narrative prose text
     */
    private Map<String, Object> payload;

    /** Present when status is FAILURE; describes what went wrong. */
    private String errorMessage;
}
