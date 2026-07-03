package com.uw.copilot.integration;

import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Shared COPE extraction payloads for integration tests. Mirrors the shape the
 * Python worker's EXTRACT handler emits: flat field values plus nested
 * {@code confidences} and {@code source_snippets} maps.
 */
final class IntegrationFixtures {

    private IntegrationFixtures() {
    }

    /** POST an empty JSON body — avoids 415 on endpoints with optional @RequestBody. */
    static <T> ResponseEntity<T> postJson(TestRestTemplate rest, String url, Class<T> responseType) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.postForEntity(url, new HttpEntity<>("{}", headers), responseType);
    }

    /**
     * "Clean Office" — scores 15 (Accept) through the deterministic rules engine:
     * baseline 20, fire-resistive construction (0), 2016 build (0), 2-year roof (0),
     * office occupancy (0), full NFPA-13 sprinklers (-12), central-station alarm (-4),
     * plus the governing peril contribution from enrichment.
     */
    static Map<String, Object> cleanOfficeCope() {
        Map<String, Object> confidences = new LinkedHashMap<>();
        confidences.put("construction_type", 0.95);
        confidences.put("year_built", 0.95);
        confidences.put("occupancy_type", 0.98);
        confidences.put("total_insured_value", 0.88);
        confidences.put("address", 0.99);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("construction_type", "Fire Resistive");
        payload.put("year_built", "2016");
        payload.put("roof_age", "2");
        payload.put("occupancy_type", "Office");
        payload.put("sprinklers", "Full NFPA-13");
        payload.put("alarm_type", "Central Station");
        payload.put("total_insured_value", "1000000");
        payload.put("address", "100 Main St Springfield");
        payload.put("confidences", confidences);
        payload.put("source_snippets", Map.of());
        return payload;
    }

    /**
     * Same as {@link #cleanOfficeCope()} but with {@code total_insured_value}
     * omitted, so the rules engine's TIV prerequisite gate fails and the
     * submission lands in FAILED_SCORING.
     */
    static Map<String, Object> cleanOfficeCopeNoTiv() {
        Map<String, Object> payload = cleanOfficeCope();
        payload.remove("total_insured_value");
        return payload;
    }
}
