package com.uw.copilot.messaging;

import com.uw.copilot.common.EventLogger;
import com.uw.copilot.orchestration.OrchestrationService;
import com.uw.copilot.submission.SubmissionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for DlqListener (ticket B2).
 *
 * Covers:
 *   - EXTRACT DLQ  → submissionService.markFailed(…, "FAILED_AI", …)
 *   - VISION  DLQ  → submissionService.markFailed(…, "FAILED_AI", …)
 *   - NARRATIVE DLQ → orchestrationService.applyNarrativeFallback(…) — never FAILED_AI
 *     (CLAUDE.md invariant #4)
 */
class DlqListenerTest {

    private SubmissionService    submissionService;
    private OrchestrationService orchestrationService;
    private EventLogger          eventLogger;
    private DlqListener          listener;

    @BeforeEach
    void setUp() {
        submissionService    = mock(SubmissionService.class);
        orchestrationService = mock(OrchestrationService.class);
        eventLogger          = mock(EventLogger.class);

        listener = new DlqListener(submissionService, orchestrationService, eventLogger);
    }

    private TaskMessage dlqMessage(String taskType) {
        return TaskMessage.builder()
                .taskId(UUID.randomUUID())
                .submissionId(UUID.randomUUID())
                .taskType(taskType)
                .retryCount(3)
                .build();
    }

    // -------------------------------------------------------------------------
    // EXTRACT exhausted retries
    // -------------------------------------------------------------------------

    @Test
    void handleDlqText_extractTask_marksSubmissionFailedAi() {
        TaskMessage msg = dlqMessage("EXTRACT");

        listener.handleDlqText(msg);

        verify(submissionService).markFailed(
                eq(msg.getSubmissionId()),
                eq("FAILED_AI"),
                contains("EXTRACT")
        );
    }

    @Test
    void handleDlqText_extractTask_doesNotCallNarrativeFallback() {
        TaskMessage msg = dlqMessage("EXTRACT");

        listener.handleDlqText(msg);

        verify(orchestrationService, never()).applyNarrativeFallback(any(), any());
    }

    // -------------------------------------------------------------------------
    // VISION exhausted retries
    // -------------------------------------------------------------------------

    @Test
    void handleDlqVision_visionTask_marksSubmissionFailedAi() {
        TaskMessage msg = dlqMessage("VISION");

        listener.handleDlqVision(msg);

        verify(submissionService).markFailed(
                eq(msg.getSubmissionId()),
                eq("FAILED_AI"),
                contains("VISION")
        );
    }

    @Test
    void handleDlqVision_visionTask_doesNotCallNarrativeFallback() {
        TaskMessage msg = dlqMessage("VISION");

        listener.handleDlqVision(msg);

        verify(orchestrationService, never()).applyNarrativeFallback(any(), any());
    }

    // -------------------------------------------------------------------------
    // NARRATIVE exhausted retries — invariant #4: must never cause FAILED_AI
    // -------------------------------------------------------------------------

    @Test
    void handleDlqText_narrativeTask_callsNarrativeFallback() {
        TaskMessage msg = dlqMessage("NARRATIVE");

        listener.handleDlqText(msg);

        verify(orchestrationService).applyNarrativeFallback(
                eq(msg.getSubmissionId()),
                eq(msg.getTaskId())
        );
    }

    @Test
    void handleDlqText_narrativeTask_neverCallsMarkFailed() {
        TaskMessage msg = dlqMessage("NARRATIVE");

        listener.handleDlqText(msg);

        verify(submissionService, never()).markFailed(any(), any(), any());
    }

    // -------------------------------------------------------------------------
    // Event logging side-effects
    // -------------------------------------------------------------------------

    @Test
    void handleDlqText_extractTask_logsFailureEvent() {
        TaskMessage msg = dlqMessage("EXTRACT");

        listener.handleDlqText(msg);

        verify(eventLogger).log(
                eq(msg.getSubmissionId()),
                eq(msg.getTaskId()),
                eq("EXTRACT_FAILED_AI"),
                eq("FAILURE"),
                eq("SYSTEM"),
                anyMap()
        );
    }

    @Test
    void handleDlqText_narrativeTask_logsFallbackEvent() {
        TaskMessage msg = dlqMessage("NARRATIVE");

        listener.handleDlqText(msg);

        verify(eventLogger).log(
                eq(msg.getSubmissionId()),
                eq(msg.getTaskId()),
                eq("NARRATIVE_FALLBACK_APPLIED"),
                eq("SUCCESS"),
                eq("SYSTEM"),
                anyMap()
        );
    }
}
