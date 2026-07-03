package com.uw.copilot.integration;

import com.uw.copilot.messaging.TaskMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import static com.uw.copilot.messaging.RabbitTopologyConfig.Q_TASK_TEXT;
import static com.uw.copilot.messaging.RabbitTopologyConfig.Q_TASK_VISION;

/**
 * Test helper that pulls task messages the orchestrator has published, standing in for
 * the Python worker's consumer. Tests use it to assert what work was dispatched and to
 * grab the {@code taskId}/{@code submissionId} needed to fabricate a matching result
 * via {@link MockResultPublisher}.
 */
@Component
@Profile("integration")
@RequiredArgsConstructor
public class TaskDrainer {

    private final RabbitTemplate rabbitTemplate;

    /** Blocking receive of the next text (EXTRACT/NARRATIVE) task; null on timeout. */
    public TaskMessage drainTextTask(long timeoutMs) {
        return (TaskMessage) rabbitTemplate.receiveAndConvert(Q_TASK_TEXT, timeoutMs);
    }

    /** Blocking receive of the next vision task; null on timeout. */
    public TaskMessage drainVisionTask(long timeoutMs) {
        return (TaskMessage) rabbitTemplate.receiveAndConvert(Q_TASK_VISION, timeoutMs);
    }
}
