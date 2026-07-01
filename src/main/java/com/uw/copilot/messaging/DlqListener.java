package com.uw.copilot.messaging;

import com.uw.copilot.common.EventLogger;
import com.uw.copilot.orchestration.OrchestrationService;
import com.uw.copilot.submission.SubmissionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Consumes dead-letter messages from DLQ queues after retries are exhausted.
 *
 * Branch logic (see docs/LLD.md §4 and CLAUDE.md invariant #4):
 *   EXTRACT / VISION → terminal failure: mark submission FAILED_AI.
 *   NARRATIVE        → soft failure: apply template fallback, still reach DECIDED.
 *
 * @Lazy on both services breaks circular dependency chains similar to ResultListener.
 */
@Slf4j
@Component
public class DlqListener {

    private final SubmissionService submissionService;
    private final OrchestrationService orchestrationService;
    private final EventLogger eventLogger;

    @Autowired
    public DlqListener(@Lazy SubmissionService submissionService,
                       @Lazy OrchestrationService orchestrationService,
                       EventLogger eventLogger) {
        this.submissionService = submissionService;
        this.orchestrationService = orchestrationService;
        this.eventLogger = eventLogger;
    }

    @RabbitListener(queues = RabbitTopologyConfig.Q_DLQ_TEXT)
    public void handleDlqText(TaskMessage msg) {
        handleDlq(msg);
    }

    @RabbitListener(queues = RabbitTopologyConfig.Q_DLQ_VISION)
    public void handleDlqVision(TaskMessage msg) {
        handleDlq(msg);
    }

    private void handleDlq(TaskMessage msg) {
        log.warn("DlqListener: retries exhausted for taskId={} submissionId={} taskType={}",
                msg.getTaskId(), msg.getSubmissionId(), msg.getTaskType());

        String taskType = msg.getTaskType();

        if ("NARRATIVE".equalsIgnoreCase(taskType)) {
            // Invariant #4: narrative failure must never cause FAILED_AI.
            // Apply a template narrative and still reach DECIDED.
            log.info("DlqListener: applying narrative fallback for submissionId={}", msg.getSubmissionId());
            orchestrationService.applyNarrativeFallback(msg.getSubmissionId(), msg.getTaskId());

            eventLogger.log(
                    msg.getSubmissionId(),
                    msg.getTaskId(),
                    "NARRATIVE_FALLBACK_APPLIED",
                    "SUCCESS",
                    "SYSTEM",
                    Map.of("taskType", taskType, "reason", "retries_exhausted")
            );
        } else {
            // EXTRACT or VISION — these are critical; mark the submission as failed.
            String reason = "Retries exhausted for " + taskType;
            submissionService.markFailed(msg.getSubmissionId(), "FAILED_AI", reason);

            eventLogger.log(
                    msg.getSubmissionId(),
                    msg.getTaskId(),
                    taskType + "_FAILED_AI",
                    "FAILURE",
                    "SYSTEM",
                    Map.of("taskType", taskType, "reason", reason, "retryCount", String.valueOf(msg.getRetryCount()))
            );

            log.error("DlqListener: submission {} marked FAILED_AI — {}", msg.getSubmissionId(), reason);
        }
    }
}
