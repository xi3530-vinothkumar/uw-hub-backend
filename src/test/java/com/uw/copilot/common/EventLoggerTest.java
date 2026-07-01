package com.uw.copilot.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.uw.copilot.submission.Submission;
import com.uw.copilot.submission.SubmissionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

/**
 * Unit tests for EventLogger (ticket B2).
 *
 * Covers:
 *   - Successful append of an EventLog row.
 *   - Exception during save is swallowed — never propagates (invariant #6).
 *   - Null / empty detail is handled gracefully.
 */
class EventLoggerTest {

    private EventLogRepository   repo;
    private SubmissionRepository submissionRepo;
    private EventLogger          logger;

    @BeforeEach
    void setUp() {
        repo           = mock(EventLogRepository.class);
        submissionRepo = mock(SubmissionRepository.class);
        logger         = new EventLogger(repo, submissionRepo, new ObjectMapper());
    }

    @Test
    void log_savesEventLogWithCorrectFields() {
        UUID submissionId = UUID.randomUUID();
        UUID taskId       = UUID.randomUUID();
        Submission sub    = mock(Submission.class);

        when(submissionRepo.getReferenceById(submissionId)).thenReturn(sub);

        logger.log(submissionId, taskId, "EXTRACT_COMPLETED", "SUCCESS", "SYSTEM",
                Map.of("taskType", "EXTRACT"));

        verify(repo).save(argThat(entry ->
                entry.getEventType().equals("EXTRACT_COMPLETED") &&
                entry.getStatus().equals("SUCCESS") &&
                entry.getActor().equals("SYSTEM") &&
                entry.getTaskId().equals(taskId) &&
                entry.getDetail() != null &&
                entry.getDetail().contains("EXTRACT")
        ));
    }

    @Test
    void log_swallowsExceptionFromSave() {
        UUID submissionId = UUID.randomUUID();
        Submission sub    = mock(Submission.class);

        when(submissionRepo.getReferenceById(submissionId)).thenReturn(sub);
        doThrow(new RuntimeException("DB is down")).when(repo).save(any());

        // Must not throw
        logger.log(submissionId, null, "SOME_EVENT", "SUCCESS", "SYSTEM", null);
    }

    @Test
    void log_swallowsExceptionFromGetReference() {
        UUID submissionId = UUID.randomUUID();

        when(submissionRepo.getReferenceById(submissionId))
                .thenThrow(new RuntimeException("No such submission"));

        // Must not throw
        logger.log(submissionId, null, "SOME_EVENT", "SUCCESS", "SYSTEM", null);

        verify(repo, never()).save(any());
    }

    @Test
    void log_nullDetail_doesNotFailSerialization() {
        UUID submissionId = UUID.randomUUID();
        Submission sub    = mock(Submission.class);
        when(submissionRepo.getReferenceById(submissionId)).thenReturn(sub);

        logger.log(submissionId, null, "EVENT", "SUCCESS", "SYSTEM", null);

        // detail should be null (not an empty JSON object)
        verify(repo).save(argThat(entry -> entry.getDetail() == null));
    }

    @Test
    void log_emptyDetail_doesNotSerialize() {
        UUID submissionId = UUID.randomUUID();
        Submission sub    = mock(Submission.class);
        when(submissionRepo.getReferenceById(submissionId)).thenReturn(sub);

        logger.log(submissionId, null, "EVENT", "SUCCESS", "SYSTEM", Map.of());

        verify(repo).save(argThat(entry -> entry.getDetail() == null));
    }

    @Test
    void log_nullTaskId_isAllowed() {
        UUID submissionId = UUID.randomUUID();
        Submission sub    = mock(Submission.class);
        when(submissionRepo.getReferenceById(submissionId)).thenReturn(sub);

        logger.log(submissionId, null, "EVENT", "SUCCESS", "SYSTEM", null);

        verify(repo).save(argThat(entry -> entry.getTaskId() == null));
    }
}
