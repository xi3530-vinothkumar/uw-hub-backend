package com.uw.copilot.integration;

import com.uw.copilot.api.dto.CreateSubmissionRequest;
import com.uw.copilot.api.dto.SubmissionResponse;
import com.uw.copilot.messaging.TaskMessage;
import com.uw.copilot.submission.SubmissionRepository;
import com.uw.copilot.submission.SubmissionStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;

import static com.uw.copilot.integration.IntegrationFixtures.postJson;
import static com.uw.copilot.integration.StatusPoller.awaitStatus;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A critical EXTRACT task exhausting retries (landing on the DLQ) is a hard
 * failure: the DlqListener marks the submission FAILED_AI.
 */
class FailedAiIT extends IntegrationTestBase {

    @LocalServerPort int port;

    @Autowired TestRestTemplate restTemplate;
    @Autowired SubmissionRepository submissionRepository;
    @Autowired TaskDrainer taskDrainer;
    @Autowired MockResultPublisher mockResultPublisher;

    private String baseUrl() {
        return "http://localhost:" + port + "/api/v1";
    }

    @Test
    void extractDlq_marksFailedAi() {
        String base = baseUrl();

        ResponseEntity<SubmissionResponse> created = restTemplate.postForEntity(
                base + "/submissions",
                new CreateSubmissionRequest("Extract DLQ failure case."),
                SubmissionResponse.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID id = created.getBody().id();

        postJson(restTemplate, base + "/submissions/" + id + "/extract", Void.class);
        TaskMessage extractTask = taskDrainer.drainTextTask(5000);
        assertThat(extractTask).isNotNull();
        assertThat(extractTask.getTaskType()).isEqualTo("EXTRACT");

        // Retries exhausted → poison message lands on the text DLQ
        mockResultPublisher.publishToDlqText(extractTask);

        awaitStatus(submissionRepository, id, Set.of(SubmissionStatus.FAILED_AI), Duration.ofSeconds(20));
    }
}
