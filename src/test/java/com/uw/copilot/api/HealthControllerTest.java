package com.uw.copilot.api;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.Map;
import java.util.Properties;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Slice tests for {@link HealthController} (ticket A2).
 *
 * Uses @WebMvcTest to spin up only the web layer. All infrastructure beans
 * (DataSource, ConnectionFactory, AmqpAdmin, WorkerHealthClient) are replaced
 * with Mockito mocks so no real Postgres or RabbitMQ connection is needed.
 */
@WebMvcTest(HealthController.class)
class HealthControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockBean
    WorkerHealthClient workerHealthClient;

    @MockBean
    AmqpAdmin amqpAdmin;

    @MockBean
    DataSource dataSource;

    /**
     * ConnectionFactory is required by Spring AMQP auto-configuration that is
     * loaded even in a @WebMvcTest slice; mocking it prevents context startup failure.
     */
    @MockBean
    ConnectionFactory connectionFactory;

    // -------------------------------------------------------------------------
    // Test 1: all components UP → 200 + status=UP
    // -------------------------------------------------------------------------

    @Test
    void health_allUp() throws Exception {
        // DB: return a valid connection
        Connection mockConn = mock(Connection.class);
        when(mockConn.isValid(1)).thenReturn(true);
        when(dataSource.getConnection()).thenReturn(mockConn);

        // RabbitMQ: queue exists
        when(amqpAdmin.getQueueProperties(any())).thenReturn(new Properties());

        // Worker: UP
        when(workerHealthClient.ping()).thenReturn(Map.of("status", "UP"));

        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.rabbit.status").value("UP"))
                .andExpect(jsonPath("$.components.worker.status").value("UP"));
    }

    // -------------------------------------------------------------------------
    // Test 2: DB down → 503 + components.db.status=DOWN
    // -------------------------------------------------------------------------

    @Test
    void health_dbDown() throws Exception {
        // DB: throw to simulate connectivity failure
        when(dataSource.getConnection()).thenThrow(new RuntimeException("Connection refused"));

        // RabbitMQ: UP
        when(amqpAdmin.getQueueProperties(any())).thenReturn(new Properties());

        // Worker: UP
        when(workerHealthClient.ping()).thenReturn(Map.of("status", "UP"));

        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.components.db.status").value("DOWN"));
    }

    // -------------------------------------------------------------------------
    // Test 3: RabbitMQ down (queue not found) → 503 + components.rabbit.status=DOWN
    // -------------------------------------------------------------------------

    @Test
    void health_rabbitDown() throws Exception {
        // DB: UP
        Connection mockConn = mock(Connection.class);
        when(mockConn.isValid(1)).thenReturn(true);
        when(dataSource.getConnection()).thenReturn(mockConn);

        // RabbitMQ: getQueueProperties returns null (queue not found)
        when(amqpAdmin.getQueueProperties(any())).thenReturn(null);

        // Worker: UP
        when(workerHealthClient.ping()).thenReturn(Map.of("status", "UP"));

        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.components.rabbit.status").value("DOWN"));
    }

    // -------------------------------------------------------------------------
    // Test 4: worker DOWN → 503 + components.worker.status=DOWN
    // -------------------------------------------------------------------------

    @Test
    void health_workerDown() throws Exception {
        // DB: UP
        Connection mockConn = mock(Connection.class);
        when(mockConn.isValid(1)).thenReturn(true);
        when(dataSource.getConnection()).thenReturn(mockConn);

        // RabbitMQ: UP
        when(amqpAdmin.getQueueProperties(any())).thenReturn(new Properties());

        // Worker: DOWN (connection refused)
        when(workerHealthClient.ping()).thenReturn(
                Map.of("status", "DOWN", "error", "connection refused"));

        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.components.worker.status").value("DOWN"))
                .andExpect(jsonPath("$.components.worker.error").value("connection refused"));
    }
}
