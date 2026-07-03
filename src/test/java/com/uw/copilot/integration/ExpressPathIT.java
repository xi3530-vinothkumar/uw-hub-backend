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

import static com.uw.copilot.integration.IntegrationFixtures.cleanOfficeCope;
import static com.uw.copilot.integration.IntegrationFixtures.postJson;
import static com.uw.copilot.integration.StatusPoller.awaitStatus;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Express path (POST /evaluate): the pipeline auto-skips the COPE review step
 * (REVIEWED reached without an operator action) and runs enrichment + scoring
 * automatically, publishing the NARRATIVE task on its own.
 */
class ExpressPathIT extends IntegrationTestBase {

    @LocalServerPort int port;

    @Autowired TestRestTemplate restTemplate;
    @Autowired SubmissionRepository submissionRepository;
    @Autowired TaskDrainer taskDrainer;
    @Autowired MockResultPublisher mockResultPublisher;

    private String baseUrl() {
        return "http://localhost:" + port + "/api/v1";
    }

    @Test
    void expressPipeline_autoSkipsReview() {
        String base = baseUrl();

        // Create + evaluate (express)
        ResponseEntity<SubmissionResponse> created = restTemplate.postForEntity(
                base + "/submissions",
                new CreateSubmissionRequest("Express: clean office, fire resistive, sprinklered."),
                SubmissionResponse.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID id = created.getBody().id();

        postJson(restTemplate, base + "/submissions/" + id + "/evaluate", Void.class);

        // Drain the EXTRACT task, publish success
        TaskMessage extractTask = taskDrainer.drainTextTask(5000);
        assertThat(extractTask).isNotNull();
        assertThat(extractTask.getTaskType()).isEqualTo("EXTRACT");
        mockResultPublisher.publishExtractSuccess(extractTask.getTaskId(), id, cleanOfficeCope());

        // Review is auto-skipped, then enrichment + scoring auto-run
        awaitStatus(submissionRepository, id, Set.of(SubmissionStatus.SCORED), Duration.ofSeconds(60));

        // Scoring auto-published the NARRATIVE task — drain it and complete
        TaskMessage narrativeTask = taskDrainer.drainTextTask(8000);
        assertThat(narrativeTask).isNotNull();
        assertThat(narrativeTask.getTaskType()).isEqualTo("NARRATIVE");
        mockResultPublisher.publishNarrativeSuccess(
                narrativeTask.getTaskId(), id, "Accept-level risk.", "Standard rate.");
        awaitStatus(submissionRepository, id, Set.of(SubmissionStatus.DECIDED), Duration.ofSeconds(30));

        // expressPath flag surfaces in the response
        ResponseEntity<SubmissionResponse> details = restTemplate.getForEntity(
                base + "/submissions/" + id, SubmissionResponse.class);
        assertThat(details.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(details.getBody().expressPath()).isTrue();
    }
}
