package com.uw.copilot.api;

import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Public health endpoint — aggregates Postgres, RabbitMQ, and Python AI worker readiness.
 * The frontend uses this single endpoint to determine overall system readiness.
 *
 * <p>Returns HTTP 200 when all components are UP, HTTP 503 when any component is DOWN.
 */
@RestController
@RequestMapping("/api/v1")
public class HealthController {

    private final DataSource dataSource;
    private final AmqpAdmin amqpAdmin;
    private final WorkerHealthClient workerHealthClient;

    public HealthController(DataSource dataSource,
                            AmqpAdmin amqpAdmin,
                            WorkerHealthClient workerHealthClient) {
        this.dataSource = dataSource;
        this.amqpAdmin = amqpAdmin;
        this.workerHealthClient = workerHealthClient;
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        Map<String, Object> dbStatus = checkDatabase();
        Map<String, Object> rabbitStatus = checkRabbitMq();
        Map<String, Object> workerStatus = workerHealthClient.ping();

        boolean anyDown = isDown(dbStatus) || isDown(rabbitStatus) || isDown(workerStatus);
        String overallStatus = anyDown ? "DEGRADED" : "UP";

        Map<String, Object> components = new LinkedHashMap<>();
        components.put("db", dbStatus);
        components.put("rabbit", rabbitStatus);
        components.put("worker", workerStatus);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", overallStatus);
        body.put("components", components);

        HttpStatus httpStatus = anyDown ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.OK;
        return ResponseEntity.status(httpStatus).body(body);
    }

    private Map<String, Object> checkDatabase() {
        try (Connection conn = dataSource.getConnection()) {
            boolean valid = conn.isValid(1);
            return valid
                    ? Map.of("status", "UP")
                    : Map.of("status", "DOWN", "error", "Connection validation returned false");
        } catch (Exception e) {
            return Map.of("status", "DOWN", "error", e.getMessage());
        }
    }

    private Map<String, Object> checkRabbitMq() {
        try {
            java.util.Properties props = amqpAdmin.getQueueProperties("queue.task.text");
            if (props == null) {
                return Map.of("status", "DOWN", "error", "Queue 'queue.task.text' not found");
            }
            return Map.of("status", "UP");
        } catch (Exception e) {
            return Map.of("status", "DOWN", "error", e.getMessage());
        }
    }

    private boolean isDown(Map<String, Object> componentStatus) {
        Object status = componentStatus.get("status");
        return !"UP".equals(status);
    }
}
