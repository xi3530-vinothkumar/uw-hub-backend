package com.uw.copilot.messaging;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;
import java.util.UUID;

/**
 * Task message published by Java and consumed by the Python AI worker.
 * Routing key determines which queue receives the message (text or vision).
 * See docs/LLD.md §3 for the message contract.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TaskMessage {

    /** Unique ID for this task invocation; used for idempotency in task_results. */
    private UUID taskId;

    /** Owning submission. */
    private UUID submissionId;

    /**
     * Logical task type: EXTRACT, VISION, or NARRATIVE.
     * Determines the handler in the Python worker.
     */
    private String taskType;

    /**
     * Task-specific payload.
     * EXTRACT:   {submissionText}
     * VISION:    {imageBase64, mediaType}
     * NARRATIVE: {profile, perils, photoFindings, compositeScore, band}
     */
    private Map<String, String> payload;

    /** Number of retries already attempted; incremented by the Python worker before re-publishing. */
    @Builder.Default
    private int retryCount = 0;
}
