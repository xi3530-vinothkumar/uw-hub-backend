package com.uw.copilot.integration;

import com.uw.copilot.api.dto.CreateSubmissionRequest;
import com.uw.copilot.api.dto.SubmissionResponse;
import com.uw.copilot.messaging.TaskMessage;
import com.uw.copilot.submission.SubmissionRepository;
import com.uw.copilot.submission.SubmissionStatus;
import com.uw.copilot.submission.TaskResultRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;

import static com.uw.copilot.integration.IntegrationFixtures.cleanOfficeCope;
import static com.uw.copilot.integration.IntegrationFixtures.postJson;
import static com.uw.copilot.integration.StatusPoller.awaitStatus;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Idempotency: a duplicate result delivery carrying the same {@code taskId} must
 * be dropped by the ResultListener's task_results guard — no second row, no
 * double state advance (CLAUDE.md invariant #6).
 *
 * The express pipeline advances quickly past EXTRACTED → REVIEWED → ENRICHED →
 * SCORED. We wait for SCORED (which guarantees the first EXTRACT was processed)
 * rather than EXTRACTED (which may be missed at 300ms poll intervals).
 */
class IdempotencyIT extends IntegrationTestBase {

    @LocalServerPort int port;

    @Autowired TestRestTemplate restTemplate;
    @Autowired SubmissionRepository submissionRepository;
    @Autowired TaskResultRepository taskResultRepository;
    @Autowired TaskDrainer taskDrainer;
    @Autowired MockResultPublisher mockResultPublisher;

    private String baseUrl() {
        return "http://localhost:" + port + "/api/v1";
    }

    @Test
    void duplicateResult_noExtraRows() throws InterruptedException {
        String base = baseUrl();

        ResponseEntity<SubmissionResponse> created = restTemplate.postForEntity(
                base + "/submissions",
                new CreateSubmissionRequest("Idempotency: clean office."),
                SubmissionResponse.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID id = created.getBody().id();

        postJson(restTemplate, base + "/submissions/" + id + "/evaluate", Void.class);
        TaskMessage extractTask = taskDrainer.drainTextTask(5000);
        assertThat(extractTask).isNotNull();
        UUID taskId = extractTask.getTaskId();

        // Publish the SAME result twice — the second must be ignored by the idempotency guard
        mockResultPublisher.publishExtractSuccess(taskId, id, cleanOfficeCope());
        mockResultPublisher.publishExtractSuccess(taskId, id, cleanOfficeCope());

        // Wait for SCORED: the express pipeline advances EXTRACTED → REVIEWED → ENRICHED → SCORED
        // quickly (well under 300ms poll interval), so we use SCORED as the "first EXTRACT
        // processed" sentinel rather than EXTRACTED (which may be polled past).
        awaitStatus(submissionRepository, id,
                Set.of(SubmissionStatus.SCORED, SubmissionStatus.DECIDED),
                Duration.ofSeconds(60));

        // Give the second (duplicate) message time to be processed and dropped
        Thread.sleep(1500);

        assertThat(taskResultRepository.existsByTaskId(taskId)).isTrue();

        long rowsForTask = taskResultRepository.findAll().stream()
                .filter(tr -> taskId.equals(tr.getTaskId()))
                .count();
        assertThat(rowsForTask).isEqualTo(1L);
    }
}
