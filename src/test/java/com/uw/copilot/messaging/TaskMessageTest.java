package com.uw.copilot.messaging;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for TaskMessage — builder, defaults, and field round-trip.
 */
class TaskMessageTest {

    @Test
    void builderSetsAllFields() {
        UUID taskId       = UUID.randomUUID();
        UUID submissionId = UUID.randomUUID();
        Map<String, String> payload = Map.of("submissionText", "raw text here");

        TaskMessage msg = TaskMessage.builder()
                .taskId(taskId)
                .submissionId(submissionId)
                .taskType("EXTRACT")
                .payload(payload)
                .retryCount(2)
                .build();

        assertEquals(taskId,       msg.getTaskId());
        assertEquals(submissionId, msg.getSubmissionId());
        assertEquals("EXTRACT",    msg.getTaskType());
        assertEquals(payload,      msg.getPayload());
        assertEquals(2,            msg.getRetryCount());
    }

    @Test
    void defaultRetryCountIsZero() {
        TaskMessage msg = TaskMessage.builder()
                .taskId(UUID.randomUUID())
                .submissionId(UUID.randomUUID())
                .taskType("VISION")
                .build();

        assertEquals(0, msg.getRetryCount(), "retryCount default must be 0");
    }

    @Test
    void noArgsConstructorProducesNullFields() {
        TaskMessage msg = new TaskMessage();
        assertNull(msg.getTaskId());
        assertNull(msg.getSubmissionId());
        assertNull(msg.getTaskType());
        assertNull(msg.getPayload());
    }

    @Test
    void allArgsConstructor() {
        UUID taskId       = UUID.randomUUID();
        UUID submissionId = UUID.randomUUID();
        Map<String, String> payload = Map.of("key", "val");

        TaskMessage msg = new TaskMessage(taskId, submissionId, "NARRATIVE", payload, 1);

        assertEquals(taskId,       msg.getTaskId());
        assertEquals(submissionId, msg.getSubmissionId());
        assertEquals("NARRATIVE",  msg.getTaskType());
        assertEquals(payload,      msg.getPayload());
        assertEquals(1,            msg.getRetryCount());
    }

    @Test
    void settersWork() {
        TaskMessage msg = new TaskMessage();
        UUID id = UUID.randomUUID();
        msg.setTaskId(id);
        msg.setRetryCount(3);
        assertEquals(id, msg.getTaskId());
        assertEquals(3, msg.getRetryCount());
    }
}
