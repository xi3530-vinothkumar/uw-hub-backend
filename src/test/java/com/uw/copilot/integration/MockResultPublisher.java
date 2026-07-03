package com.uw.copilot.integration;

import com.uw.copilot.messaging.ResultMessage;
import com.uw.copilot.messaging.TaskMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

import static com.uw.copilot.messaging.RabbitTopologyConfig.EX_DLX;
import static com.uw.copilot.messaging.RabbitTopologyConfig.EX_TASKS;
import static com.uw.copilot.messaging.RabbitTopologyConfig.RK_RESULT;
import static com.uw.copilot.messaging.RabbitTopologyConfig.RK_TEXT;
import static com.uw.copilot.messaging.RabbitTopologyConfig.RK_VISION;

/**
 * Test double that impersonates the Python AI worker. Instead of running Ollama it
 * publishes canned {@link ResultMessage}s straight onto {@code queue.result} (via
 * {@code EX_TASKS} + {@code RK_RESULT}), so integration tests can drive the Java
 * orchestrator's result-handling paths deterministically. It can also drop task
 * messages onto the DLQ to exercise the poison-message paths.
 */
@Component
@Profile("integration")
@RequiredArgsConstructor
public class MockResultPublisher {

    private final RabbitTemplate rabbitTemplate;

    // ---- EXTRACT (text) ----

    public void publishExtractSuccess(UUID taskId, UUID submissionId, Map<String, Object> copeFields) {
        publishResult(ResultMessage.builder()
            .taskId(taskId)
            .submissionId(submissionId)
            .taskType("EXTRACT")
            .status("SUCCESS")
            .payload(copeFields)
            .build());
    }

    public void publishExtractFailure(UUID taskId, UUID submissionId, String error) {
        publishResult(ResultMessage.builder()
            .taskId(taskId)
            .submissionId(submissionId)
            .taskType("EXTRACT")
            .status("FAILURE")
            .errorMessage(error)
            .build());
    }

    // ---- VISION ----

    public void publishVisionSuccess(UUID taskId, UUID submissionId, UUID photoId,
                                     int conditionScore, String summary) {
        publishResult(ResultMessage.builder()
            .taskId(taskId)
            .submissionId(submissionId)
            .taskType("VISION")
            .status("SUCCESS")
            .payload(Map.of(
                "photoId", photoId.toString(),
                "condition_score", conditionScore,
                "summary", summary))
            .build());
    }

    public void publishVisionFailure(UUID taskId, UUID submissionId, UUID photoId, String error) {
        publishResult(ResultMessage.builder()
            .taskId(taskId)
            .submissionId(submissionId)
            .taskType("VISION")
            .status("FAILURE")
            .payload(Map.of("photoId", photoId.toString()))
            .errorMessage(error)
            .build());
    }

    // ---- NARRATIVE ----

    public void publishNarrativeSuccess(UUID taskId, UUID submissionId, String narrative, String pricing) {
        publishResult(ResultMessage.builder()
            .taskId(taskId)
            .submissionId(submissionId)
            .taskType("NARRATIVE")
            .status("SUCCESS")
            .payload(Map.of(
                "narrative", narrative,
                "pricing", pricing))
            .build());
    }

    public void publishNarrativeFailure(UUID taskId, UUID submissionId, String error) {
        publishResult(ResultMessage.builder()
            .taskId(taskId)
            .submissionId(submissionId)
            .taskType("NARRATIVE")
            .status("FAILURE")
            .errorMessage(error)
            .build());
    }

    // ---- DLQ (poison-message paths) ----

    public void publishToDlqText(TaskMessage msg) {
        rabbitTemplate.convertAndSend(EX_DLX, RK_TEXT, msg);
    }

    public void publishToDlqVision(TaskMessage msg) {
        rabbitTemplate.convertAndSend(EX_DLX, RK_VISION, msg);
    }

    // ---- shared ----

    private void publishResult(ResultMessage result) {
        rabbitTemplate.convertAndSend(EX_TASKS, RK_RESULT, result);
    }
}
