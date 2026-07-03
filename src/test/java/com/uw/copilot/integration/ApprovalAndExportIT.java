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
 * Export is gated on HUMAN_APPROVED (CLAUDE.md invariant #3): a DECIDED-but-not-
 * approved decision returns 409, and only after approval does export return 200.
 */
class ApprovalAndExportIT extends IntegrationTestBase {

    @LocalServerPort int port;

    @Autowired TestRestTemplate restTemplate;
    @Autowired SubmissionRepository submissionRepository;
    @Autowired TaskDrainer taskDrainer;
    @Autowired MockResultPublisher mockResultPublisher;

    private String baseUrl() {
        return "http://localhost:" + port + "/api/v1";
    }

    @Test
    void export_beforeApproval_returns409() {
        String base = baseUrl();
        UUID id = runToDecided(base);

        ResponseEntity<Map> export = postJson(restTemplate, base + "/submissions/" + id + "/export", Map.class);
        assertThat(export.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void export_afterApproval_returns200() {
        String base = baseUrl();
        UUID id = runToDecided(base);

        postJson(restTemplate, base + "/submissions/" + id + "/decision/approve", Void.class);
        awaitStatus(submissionRepository, id, Set.of(SubmissionStatus.APPROVED), Duration.ofSeconds(15));

        ResponseEntity<Map> export = postJson(restTemplate, base + "/submissions/" + id + "/export", Map.class);
        assertThat(export.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(export.getBody()).isNotNull();
    }

    private UUID runToDecided(String base) {
        ResponseEntity<SubmissionResponse> created = restTemplate.postForEntity(
                base + "/submissions",
                new CreateSubmissionRequest("Approval/export: clean office."),
                SubmissionResponse.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID id = created.getBody().id();

        postJson(restTemplate, base + "/submissions/" + id + "/evaluate", Void.class);

        TaskMessage extractTask = taskDrainer.drainTextTask(5000);
        assertThat(extractTask).isNotNull();
        mockResultPublisher.publishExtractSuccess(extractTask.getTaskId(), id, cleanOfficeCope());

        awaitStatus(submissionRepository, id, Set.of(SubmissionStatus.SCORED), Duration.ofSeconds(60));

        TaskMessage narrativeTask = taskDrainer.drainTextTask(8000);
        assertThat(narrativeTask).isNotNull();
        assertThat(narrativeTask.getTaskType()).isEqualTo("NARRATIVE");
        mockResultPublisher.publishNarrativeSuccess(narrativeTask.getTaskId(), id,
                "Accept-level risk.", "Standard rate.");

        awaitStatus(submissionRepository, id, Set.of(SubmissionStatus.DECIDED), Duration.ofSeconds(30));
        return id;
    }
}
