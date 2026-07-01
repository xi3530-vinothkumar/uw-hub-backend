package com.uw.copilot.messaging;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * Publishes TaskMessages to the appropriate RabbitMQ routing key.
 *
 * Routing:
 *   EXTRACT   -> RK_TEXT   (queue.task.text)
 *   VISION    -> RK_VISION (queue.task.vision)
 *   NARRATIVE -> RK_TEXT   (narrative uses the text model in the Python worker)
 *
 * The RabbitTemplate is already configured with Jackson2JsonMessageConverter
 * (see MessagingConfig), so messages are serialized to JSON automatically.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskPublisher {

    private final RabbitTemplate rabbitTemplate;

    /**
     * Publish an EXTRACT task to the text queue.
     */
    public void publishTextTask(TaskMessage msg) {
        log.debug("Publishing text task taskId={} submissionId={}", msg.getTaskId(), msg.getSubmissionId());
        rabbitTemplate.convertAndSend(
                RabbitTopologyConfig.EX_TASKS,
                RabbitTopologyConfig.RK_TEXT,
                msg);
    }

    /**
     * Publish a VISION task to the vision queue.
     */
    public void publishVisionTask(TaskMessage msg) {
        log.debug("Publishing vision task taskId={} submissionId={}", msg.getTaskId(), msg.getSubmissionId());
        rabbitTemplate.convertAndSend(
                RabbitTopologyConfig.EX_TASKS,
                RabbitTopologyConfig.RK_VISION,
                msg);
    }

    /**
     * Publish a NARRATIVE task to the text queue.
     * Narrative generation uses the text model (llama3.1:8b) in the Python worker,
     * so it shares the same routing key as EXTRACT.
     */
    public void publishNarrativeTask(TaskMessage msg) {
        log.debug("Publishing narrative task taskId={} submissionId={}", msg.getTaskId(), msg.getSubmissionId());
        rabbitTemplate.convertAndSend(
                RabbitTopologyConfig.EX_TASKS,
                RabbitTopologyConfig.RK_TEXT,
                msg);
    }
}
