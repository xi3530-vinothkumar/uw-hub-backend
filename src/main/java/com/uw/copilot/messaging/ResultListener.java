package com.uw.copilot.messaging;

import com.uw.copilot.common.EventLogger;
import com.uw.copilot.orchestration.OrchestrationService;
import com.uw.copilot.submission.Submission;
import com.uw.copilot.submission.SubmissionRepository;
import com.uw.copilot.submission.TaskResult;
import com.uw.copilot.submission.TaskResultRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * Consumes result messages from queue.result.
 *
 * Idempotency: if a task_result row already exists for this taskId the message
 * is ack'd and skipped — duplicate delivery cannot corrupt state.
 *
 * Atomicity: the domain write (task_results insert) and the orchestration
 * state-machine advance happen inside one @Transactional boundary. The
 * RabbitMQ ack happens automatically after the method returns without exception.
 *
 * See docs/LLD.md §4 (ResultListener) and CLAUDE.md invariant #3 (idempotency).
 */
@Slf4j
@Component
public class ResultListener {

    private final TaskResultRepository taskResultRepository;
    private final SubmissionRepository submissionRepository;
    private final OrchestrationService orchestrationService;
    private final EventLogger eventLogger;

    /**
     * @Lazy on OrchestrationService breaks the potential circular dependency:
     * OrchestrationService → TaskPublisher → RabbitTemplate → (Spring AMQP) → ResultListener.
     */
    @Autowired
    public ResultListener(TaskResultRepository taskResultRepository,
                          SubmissionRepository submissionRepository,
                          @Lazy OrchestrationService orchestrationService,
                          EventLogger eventLogger) {
        this.taskResultRepository = taskResultRepository;
        this.submissionRepository = submissionRepository;
        this.orchestrationService = orchestrationService;
        this.eventLogger = eventLogger;
    }

    @Transactional
    @RabbitListener(queues = RabbitTopologyConfig.Q_RESULT)
    public void handleResult(ResultMessage msg) {
        log.debug("ResultListener received taskId={} submissionId={} taskType={} status={}",
                msg.getTaskId(), msg.getSubmissionId(), msg.getTaskType(), msg.getStatus());

        // --- Idempotency guard ---
        if (taskResultRepository.existsByTaskId(msg.getTaskId())) {
            log.info("ResultListener: duplicate delivery, skipping taskId={}", msg.getTaskId());
            return;
        }

        // --- Persist task_result row (part of the transactional boundary) ---
        Submission submission = submissionRepository.getReferenceById(msg.getSubmissionId());
        TaskResult taskResult = TaskResult.builder()
                .taskId(msg.getTaskId())
                .submission(submission)
                .taskType(msg.getTaskType())
                .status(msg.getStatus())
                .build();
        taskResultRepository.save(taskResult);

        // --- Advance the state machine ---
        orchestrationService.handleResult(msg);

        // --- Append event log (best-effort, swallows exceptions internally) ---
        // RESULT_RECEIVED records the raw "a worker result arrived" fact; the
        // per-task *_COMPLETED events are logged by the orchestration handlers.
        // (A "<taskType>_COMPLETED" name here would duplicate those.)
        eventLogger.log(
                msg.getSubmissionId(),
                msg.getTaskId(),
                EventLogger.RESULT_RECEIVED,
                msg.getStatus(),
                "SYSTEM",
                Map.of(
                        "taskType", msg.getTaskType(),
                        "status", msg.getStatus()
                )
        );

        // RabbitMQ ack fires automatically when this method returns without exception.
    }
}
