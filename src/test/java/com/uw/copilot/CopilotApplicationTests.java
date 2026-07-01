package com.uw.copilot;

import com.uw.copilot.api.WorkerHealthClient;
import com.uw.copilot.orchestration.OrchestrationService;
import com.uw.copilot.submission.SubmissionService;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

/**
 * Spring application context smoke test (ticket A2).
 *
 * @MockBean stubs prevent the context from attempting real connections to
 * RabbitMQ or the Python AI worker during CI / local unit runs.
 * @AutoConfigureTestDatabase replaces the DataSource with H2 in-memory so JPA
 * repositories initialize correctly without a real Postgres instance.
 * OrchestrationService and SubmissionService are interfaces implemented in
 * later epics (F/G); mock them here so the context wires up cleanly.
 */
@SpringBootTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
class CopilotApplicationTests {

    @MockBean ConnectionFactory connectionFactory;
    @MockBean AmqpAdmin amqpAdmin;
    @MockBean WorkerHealthClient workerHealthClient;
    @MockBean OrchestrationService orchestrationService;
    @MockBean SubmissionService submissionService;

    @Test
    void contextLoads() {
        // Verifies that the Spring application context assembles without errors.
    }
}
