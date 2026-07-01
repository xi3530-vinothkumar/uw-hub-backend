package com.uw.copilot.messaging;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for ResultMessage — builder and field round-trip.
 */
class ResultMessageTest {

    @Test
    void builderSetsAllFields() {
        UUID taskId       = UUID.randomUUID();
        UUID submissionId = UUID.randomUUID();
        Map<String, Object> payload = Map.of("condition_score", 72, "summary", "Roof in good condition");

        ResultMessage msg = ResultMessage.builder()
                .taskId(taskId)
                .submissionId(submissionId)
                .taskType("VISION")
                .status("SUCCESS")
                .payload(payload)
                .errorMessage(null)
                .build();

        assertEquals(taskId,       msg.getTaskId());
        assertEquals(submissionId, msg.getSubmissionId());
        assertEquals("VISION",     msg.getTaskType());
        assertEquals("SUCCESS",    msg.getStatus());
        assertEquals(payload,      msg.getPayload());
        assertNull(msg.getErrorMessage());
    }

    @Test
    void failureResultCarriesErrorMessage() {
        ResultMessage msg = ResultMessage.builder()
                .taskId(UUID.randomUUID())
                .submissionId(UUID.randomUUID())
                .taskType("EXTRACT")
                .status("FAILURE")
                .errorMessage("Model timeout")
                .build();

        assertEquals("FAILURE",       msg.getStatus());
        assertEquals("Model timeout", msg.getErrorMessage());
        assertNull(msg.getPayload());
    }

    @Test
    void noArgsConstructorProducesNullFields() {
        ResultMessage msg = new ResultMessage();
        assertNull(msg.getTaskId());
        assertNull(msg.getStatus());
    }

    @Test
    void allArgsConstructor() {
        UUID taskId       = UUID.randomUUID();
        UUID submissionId = UUID.randomUUID();
        Map<String, Object> payload = Map.of("narrative", "Risk is acceptable");

        ResultMessage msg = new ResultMessage(taskId, submissionId, "NARRATIVE", "SUCCESS", payload, null);

        assertEquals("NARRATIVE", msg.getTaskType());
        assertEquals("SUCCESS",   msg.getStatus());
        assertEquals(payload,     msg.getPayload());
    }
}
