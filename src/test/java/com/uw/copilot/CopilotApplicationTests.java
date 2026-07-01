package com.uw.copilot;

import com.uw.copilot.api.WorkerHealthClient;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;

import javax.sql.DataSource;

/**
 * Spring application context smoke test (ticket A2).
 *
 * @MockBean stubs prevent the context from attempting real connections to
 * Postgres, RabbitMQ, or the Python AI worker during CI / local unit runs.
 */
@SpringBootTest
class CopilotApplicationTests {

    @MockBean DataSource dataSource;
    @MockBean ConnectionFactory connectionFactory;
    @MockBean AmqpAdmin amqpAdmin;
    @MockBean WorkerHealthClient workerHealthClient;

    @Test
    void contextLoads() {
        // Verifies that the Spring application context assembles without errors.
    }
}
