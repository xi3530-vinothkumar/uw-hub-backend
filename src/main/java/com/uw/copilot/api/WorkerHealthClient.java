package com.uw.copilot.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Map;

/**
 * Thin HTTP client that pings the Python AI worker's /health endpoint.
 * Used by {@link HealthController} to surface worker readiness in the
 * composite health response.
 */
@Component
public class WorkerHealthClient {

    private final String workerHealthUrl;
    private final RestClient rest;

    public WorkerHealthClient(@Value("${uw.ai-worker.health-url}") String workerHealthUrl) {
        this.workerHealthUrl = workerHealthUrl;
        this.rest = RestClient.builder()
                .requestInitializer(request -> {
                    request.getHeaders().set("Accept", "application/json");
                })
                .build();
    }

    /**
     * GETs the worker health URL with 3 s connect + 3 s read timeouts.
     *
     * @return JSON body as a {@code Map<String,Object>} on success, or a
     *         {@code {"status":"DOWN","error":"<message>"}} map on any failure.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> ping() {
        try {
            return rest.get()
                    .uri(workerHealthUrl)
                    .retrieve()
                    .body(Map.class);
        } catch (Exception e) {
            return Map.of("status", "DOWN", "error", e.getMessage());
        }
    }
}
