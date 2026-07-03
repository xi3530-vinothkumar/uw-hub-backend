package com.uw.copilot.messaging;

import com.uw.copilot.common.EventLogger;
import com.uw.copilot.orchestration.OrchestrationService;
import com.uw.copilot.submission.Submission;
import com.uw.copilot.submission.SubmissionRepository;
import com.uw.copilot.submission.TaskResult;
import com.uw.copilot.submission.TaskResultRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for ResultListener (ticket B2).
 *
 * Covers:
 *   - Happy-path: task_result persisted, orchestration advanced, event logged.
 *   - Idempotency: duplicate delivery is silently skipped (no duplicate DB writes,
 *     no second orchestration call, no second event log).
 */
class ResultListenerTest {

    private TaskResultRepository   taskResultRepo;
    private SubmissionRepository   submissionRepo;
    private OrchestrationService   orchestrationService;
    private EventLogger            eventLogger;
    private ResultListener         listener;

    @BeforeEach
    void setUp() {
        taskResultRepo       = mock(TaskResultRepository.class);
        submissionRepo       = mock(SubmissionRepository.class);
        orchestrationService = mock(OrchestrationService.class);
        eventLogger          = mock(EventLogger.class);

        listener = new ResultListener(taskResultRepo, submissionRepo, orchestrationService, eventLogger);
    }

    private ResultMessage successMessage(String taskType) {
        return ResultMessage.builder()
                .taskId(UUID.randomUUID())
                .submissionId(UUID.randomUUID())
                .taskType(taskType)
                .status("SUCCESS")
                .build();
    }

    // -------------------------------------------------------------------------
    // Happy path
    // -------------------------------------------------------------------------

    @Test
    void handleResult_persistsTaskResultRow() {
        ResultMessage msg = successMessage("EXTRACT");
        Submission sub    = mock(Submission.class);
        when(taskResultRepo.existsByTaskId(msg.getTaskId())).thenReturn(false);
        when(submissionRepo.getReferenceById(msg.getSubmissionId())).thenReturn(sub);

        listener.handleResult(msg);

        verify(taskResultRepo).save(argThat(tr ->
                tr.getTaskId().equals(msg.getTaskId()) &&
                tr.getStatus().equals("SUCCESS") &&
                tr.getTaskType().equals("EXTRACT")
        ));
    }

    @Test
    void handleResult_callsOrchestrationService() {
        ResultMessage msg = successMessage("VISION");
        Submission sub    = mock(Submission.class);
        when(taskResultRepo.existsByTaskId(msg.getTaskId())).thenReturn(false);
        when(submissionRepo.getReferenceById(msg.getSubmissionId())).thenReturn(sub);

        listener.handleResult(msg);

        verify(orchestrationService).handleResult(msg);
    }

    @Test
    void handleResult_logsEvent() {
        ResultMessage msg = successMessage("NARRATIVE");
        Submission sub    = mock(Submission.class);
        when(taskResultRepo.existsByTaskId(msg.getTaskId())).thenReturn(false);
        when(submissionRepo.getReferenceById(msg.getSubmissionId())).thenReturn(sub);

        listener.handleResult(msg);

        // Logged as RESULT_RECEIVED (not "<taskType>_COMPLETED") so it never duplicates
        // the orchestration handlers' NARRATIVE_COMPLETED/EXTRACTION_COMPLETED events.
        verify(eventLogger).log(
                eq(msg.getSubmissionId()),
                eq(msg.getTaskId()),
                eq("RESULT_RECEIVED"),
                eq("SUCCESS"),
                eq("SYSTEM"),
                anyMap()
        );
    }

    // -------------------------------------------------------------------------
    // Idempotency: duplicate delivery
    // -------------------------------------------------------------------------

    @Test
    void handleResult_duplicateDelivery_skipsAllSideEffects() {
        ResultMessage msg = successMessage("EXTRACT");
        when(taskResultRepo.existsByTaskId(msg.getTaskId())).thenReturn(true);

        listener.handleResult(msg);

        // Must not persist another task_result row
        verify(taskResultRepo, never()).save(any(TaskResult.class));
        // Must not advance the state machine
        verify(orchestrationService, never()).handleResult(any());
        // Must not log an extra event
        verify(eventLogger, never()).log(any(), any(), any(), any(), any(), any());
    }

    @Test
    void handleResult_duplicateDelivery_doesNotQuerySubmission() {
        ResultMessage msg = successMessage("VISION");
        when(taskResultRepo.existsByTaskId(msg.getTaskId())).thenReturn(true);

        listener.handleResult(msg);

        verify(submissionRepo, never()).getReferenceById(any());
    }
}
