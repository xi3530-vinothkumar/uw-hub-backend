package com.uw.copilot.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Public health endpoint. Actuator also exposes /actuator/health with DB + RabbitMQ
 * indicators. TODO (A2): aggregate Postgres + RabbitMQ + the Python worker's /health here
 * so the frontend has one readiness endpoint.
 */
@RestController
@RequestMapping("/api/v1")
public class HealthController {

    @GetMapping("/health")
    public Map<String, Object> health() {
        // TODO A2: replace stub with real component checks (db, rabbit, worker ping).
        return Map.of("status", "UP", "note", "stub — complete in ticket A2");
    }
}
