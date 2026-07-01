package com.uw.copilot.messaging;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

/**
 * Unit tests for TaskPublisher — verifies correct exchange and routing-key usage.
 * No Spring context required; RabbitTemplate is mocked.
 */
class TaskPublisherTest {

    private RabbitTemplate rabbitTemplate;
    private TaskPublisher publisher;

    @BeforeEach
    void setUp() {
        rabbitTemplate = mock(RabbitTemplate.class);
        publisher      = new TaskPublisher(rabbitTemplate);
    }

    private TaskMessage sampleMessage(String taskType) {
        return TaskMessage.builder()
                .taskId(UUID.randomUUID())
                .submissionId(UUID.randomUUID())
                .taskType(taskType)
                .build();
    }

    // --- publishTextTask ---

    @Test
    void publishTextTask_usesTasksExchangeAndTextRoutingKey() {
        TaskMessage msg = sampleMessage("EXTRACT");

        publisher.publishTextTask(msg);

        verify(rabbitTemplate).convertAndSend(
                RabbitTopologyConfig.EX_TASKS,
                RabbitTopologyConfig.RK_TEXT,
                msg);
    }

    @Test
    void publishTextTask_passesMessageUnmodified() {
        TaskMessage msg = sampleMessage("EXTRACT");
        ArgumentCaptor<Object> bodyCaptor = ArgumentCaptor.forClass(Object.class);

        publisher.publishTextTask(msg);

        verify(rabbitTemplate).convertAndSend(
                eq(RabbitTopologyConfig.EX_TASKS),
                eq(RabbitTopologyConfig.RK_TEXT),
                bodyCaptor.capture());
        assertEquals(msg, bodyCaptor.getValue());
    }

    // --- publishVisionTask ---

    @Test
    void publishVisionTask_usesTasksExchangeAndVisionRoutingKey() {
        TaskMessage msg = sampleMessage("VISION");

        publisher.publishVisionTask(msg);

        verify(rabbitTemplate).convertAndSend(
                RabbitTopologyConfig.EX_TASKS,
                RabbitTopologyConfig.RK_VISION,
                msg);
    }

    // --- publishNarrativeTask ---

    @Test
    void publishNarrativeTask_usesTasksExchangeAndTextRoutingKey() {
        // NARRATIVE uses the text model queue — routing key must be RK_TEXT
        TaskMessage msg = sampleMessage("NARRATIVE");

        publisher.publishNarrativeTask(msg);

        verify(rabbitTemplate).convertAndSend(
                RabbitTopologyConfig.EX_TASKS,
                RabbitTopologyConfig.RK_TEXT,
                msg);
    }

    @Test
    void publishNarrativeTask_doesNotUseVisionRoutingKey() {
        TaskMessage msg = sampleMessage("NARRATIVE");

        publisher.publishNarrativeTask(msg);

        verify(rabbitTemplate, never()).convertAndSend(
                RabbitTopologyConfig.EX_TASKS,
                RabbitTopologyConfig.RK_VISION,
                msg);
    }

    // --- Verify exactly one publish per call ---

    @Test
    void eachPublishCallInvokesConvertAndSendExactlyOnce() {
        TaskMessage t = sampleMessage("EXTRACT");
        TaskMessage v = sampleMessage("VISION");
        TaskMessage n = sampleMessage("NARRATIVE");

        publisher.publishTextTask(t);
        publisher.publishVisionTask(v);
        publisher.publishNarrativeTask(n);

        verify(rabbitTemplate, times(3)).convertAndSend(anyString(), anyString(), any(Object.class));
    }
}
