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

import static com.uw.copilot.integration.IntegrationFixtures.cleanOfficeCopeNoTiv;
import static com.uw.copilot.integration.IntegrationFixtures.postJson;
import static com.uw.copilot.integration.StatusPoller.awaitStatus;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Missing TIV trips the rules engine's prerequisite gate: scoring cannot run and
 * the submission lands in FAILED_SCORING (not FAILED_AI — the AI step succeeded).
 */
class FailedScoringIT extends IntegrationTestBase {

    @LocalServerPort int port;

    @Autowired TestRestTemplate restTemplate;
    @Autowired SubmissionRepository submissionRepository;
    @Autowired TaskDrainer taskDrainer;
    @Autowired MockResultPublisher mockResultPublisher;

    private String baseUrl() {
        return "http://localhost:" + port + "/api/v1";
    }

    @Test
    void missingTiv_marksFailedScoring() {
        String base = baseUrl();

        ResponseEntity<SubmissionResponse> created = restTemplate.postForEntity(
                base + "/submissions",
                new CreateSubmissionRequest("Missing TIV: office without insured value."),
                SubmissionResponse.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID id = created.getBody().id();

        postJson(restTemplate, base + "/submissions/" + id + "/evaluate", Void.class);
        TaskMessage extractTask = taskDrainer.drainTextTask(5000);
        assertThat(extractTask).isNotNull();

        // COPE without total_insured_value
        mockResultPublisher.publishExtractSuccess(extractTask.getTaskId(), id, cleanOfficeCopeNoTiv());

        // Review auto-skipped; enrichment runs; then scoring fails on the TIV gate
        awaitStatus(submissionRepository, id, Set.of(SubmissionStatus.FAILED_SCORING), Duration.ofSeconds(60));
    }
}
