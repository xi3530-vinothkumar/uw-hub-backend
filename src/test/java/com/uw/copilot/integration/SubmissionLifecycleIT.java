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
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.uw.copilot.integration.IntegrationFixtures.cleanOfficeCope;
import static com.uw.copilot.integration.IntegrationFixtures.postJson;
import static com.uw.copilot.integration.StatusPoller.awaitStatus;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Full stepwise lifecycle: DRAFT → PROCESSING → EXTRACTED → REVIEWED → ENRICHED →
 * SCORED → DECIDED → APPROVED, driven through the public REST API with the AI
 * worker faked via {@link TaskDrainer} + {@link MockResultPublisher}.
 */
class SubmissionLifecycleIT extends IntegrationTestBase {

    @LocalServerPort int port;

    @Autowired TestRestTemplate restTemplate;
    @Autowired SubmissionRepository submissionRepository;
    @Autowired TaskDrainer taskDrainer;
    @Autowired MockResultPublisher mockResultPublisher;

    private String baseUrl() {
        return "http://localhost:" + port + "/api/v1";
    }

    @Test
    void stepwiseLifecycle_draftToApproved() {
        String base = baseUrl();

        // 1. Create submission (DRAFT)
        ResponseEntity<SubmissionResponse> created = restTemplate.postForEntity(
                base + "/submissions",
                new CreateSubmissionRequest("Clean office building, fire resistive, fully sprinklered."),
                SubmissionResponse.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID id = created.getBody().id();
        assertThat(created.getBody().status()).isEqualTo(SubmissionStatus.DRAFT);

        // 2. Start extraction (202) → PROCESSING; drain the EXTRACT task
        postJson(restTemplate, base + "/submissions/" + id + "/extract", Void.class);
        TaskMessage extractTask = taskDrainer.drainTextTask(5000);
        assertThat(extractTask).isNotNull();
        assertThat(extractTask.getTaskType()).isEqualTo("EXTRACT");

        // 3. Publish extraction success (Clean Office COPE) → EXTRACTED
        mockResultPublisher.publishExtractSuccess(
                extractTask.getTaskId(), id, cleanOfficeCope());
        awaitStatus(submissionRepository, id, SubmissionStatus.EXTRACTED);

        // 4. Confirm COPE review via /enrich → REVIEWED → ENRICHED → SCORED (pipeline is fully
        //    automatic: skipReview() → runEnrichment() → runScoring() all fire in the same async
        //    chain). Wait for SCORED; the narrative task is already in the queue by then.
        postJson(restTemplate, base + "/submissions/" + id + "/enrich", Void.class);
        awaitStatus(submissionRepository, id, Set.of(SubmissionStatus.SCORED), Duration.ofSeconds(45));

        // 5. Drain the NARRATIVE task published by runScoring; publish success → DECIDED
        TaskMessage narrativeTask = taskDrainer.drainTextTask(8000);
        assertThat(narrativeTask).isNotNull();
        assertThat(narrativeTask.getTaskType()).isEqualTo("NARRATIVE");
        mockResultPublisher.publishNarrativeSuccess(
                narrativeTask.getTaskId(), id,
                "Property presents accept-level risk.", "Standard rate.");
        awaitStatus(submissionRepository, id, Set.of(SubmissionStatus.DECIDED), Duration.ofSeconds(30));

        // 6. Approve → APPROVED, decision HUMAN_APPROVED
        postJson(restTemplate, base + "/submissions/" + id + "/decision/approve", Void.class);
        awaitStatus(submissionRepository, id, Set.of(SubmissionStatus.APPROVED), Duration.ofSeconds(15));

        ResponseEntity<Map> details = restTemplate.getForEntity(
                base + "/submissions/" + id, Map.class);
        assertThat(details.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(details.getBody().get("status")).isEqualTo("APPROVED");

        @SuppressWarnings("unchecked")
        Map<String, Object> decision = (Map<String, Object>) details.getBody().get("currentDecision");
        assertThat(decision).isNotNull();
        assertThat(decision.get("reviewStatus")).isEqualTo("HUMAN_APPROVED");
    }
}
