package com.uw.copilot.integration;

import com.uw.copilot.api.dto.CreateSubmissionRequest;
import com.uw.copilot.api.dto.SubmissionResponse;
import com.uw.copilot.messaging.TaskMessage;
import com.uw.copilot.submission.Decision;
import com.uw.copilot.submission.DecisionRepository;
import com.uw.copilot.submission.SubmissionRepository;
import com.uw.copilot.submission.SubmissionStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.uw.copilot.integration.IntegrationFixtures.cleanOfficeCope;
import static com.uw.copilot.integration.IntegrationFixtures.postJson;
import static com.uw.copilot.integration.StatusPoller.awaitStatus;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Invariant #4: a NARRATIVE task exhausting its retries (landing on the DLQ) must
 * NOT fail the submission. The DlqListener substitutes a template narrative and
 * still advances to DECIDED.
 */
class NarrativeDlqFallbackIT extends IntegrationTestBase {

    @LocalServerPort int port;

    @Autowired TestRestTemplate restTemplate;
    @Autowired SubmissionRepository submissionRepository;
    @Autowired DecisionRepository decisionRepository;
    @Autowired TaskDrainer taskDrainer;
    @Autowired MockResultPublisher mockResultPublisher;

    private String baseUrl() {
        return "http://localhost:" + port + "/api/v1";
    }

    @Test
    void narrativeDlq_templateFallback_reachesDECIDED() {
        String base = baseUrl();

        ResponseEntity<SubmissionResponse> created = restTemplate.postForEntity(
                base + "/submissions",
                new CreateSubmissionRequest("DLQ fallback: clean office."),
                SubmissionResponse.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID id = created.getBody().id();

        postJson(restTemplate, base + "/submissions/" + id + "/evaluate", Void.class);
        TaskMessage extractTask = taskDrainer.drainTextTask(5000);
        assertThat(extractTask).isNotNull();
        mockResultPublisher.publishExtractSuccess(extractTask.getTaskId(), id, cleanOfficeCope());

        // Enrichment + scoring auto-run in the express path → narrative task published
        awaitStatus(submissionRepository, id, Set.of(SubmissionStatus.SCORED), Duration.ofSeconds(60));

        // Drain the NARRATIVE task and drop it onto the DLQ (retries exhausted)
        TaskMessage narrativeTask = taskDrainer.drainTextTask(8000);
        assertThat(narrativeTask).isNotNull();
        assertThat(narrativeTask.getTaskType()).isEqualTo("NARRATIVE");
        mockResultPublisher.publishToDlqText(narrativeTask);

        // Fallback path: never FAILED_AI, always DECIDED
        awaitStatus(submissionRepository, id, Set.of(SubmissionStatus.DECIDED), Duration.ofSeconds(30));
        assertThat(submissionRepository.findById(id).get().getStatus())
                .isEqualTo(SubmissionStatus.DECIDED);

        Optional<Decision> decision = decisionRepository.findBySubmissionIdAndIsCurrentTrue(id);
        assertThat(decision).isPresent();
        assertThat(decision.get().getNarrative()).isNotNull();
    }
}
