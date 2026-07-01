package com.uw.copilot.enrichment;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/**
 * Peril source adapter for FEMA National Flood Hazard Layer (NFHL).
 *
 * <p>Queries the FEMA NFHL ArcGIS MapServer (layer 28 — flood hazard zones) with a
 * point geometry and returns a single {@link PerilExposure} row for the "flood" peril.
 *
 * <p>Score mapping (based on FEMA flood zone designations):
 * <ul>
 *   <li>Zone VE / V — coastal high-hazard: <b>severe</b>, score 85</li>
 *   <li>Zone A / AE / AO / AH — special flood hazard: <b>moderate</b>, score 65</li>
 *   <li>Zone X / D / other — minimal/undetermined: <b>low</b>, score 20</li>
 * </ul>
 *
 * <p>The circuit breaker is named "fema"; configure thresholds in application.yml under
 * {@code resilience4j.circuitbreaker.instances.fema}. Fallback returns an "unavailable"
 * exposure so the rest of the enrichment pipeline is not blocked.
 *
 * <p>See docs/LLD.md §7.
 */
@Slf4j
@Component
public class FemaFloodAdapter implements PerilSource {

    private static final String BASE_URL =
            "https://hazards.fema.gov/arcgis/rest/services/public/NFHL/MapServer/28/query";

    private static final String SOURCE_NAME = "FEMA NFHL";

    private final RestClient restClient;

    public FemaFloodAdapter(RestClient.Builder restClientBuilder) {
        this.restClient = restClientBuilder
                .baseUrl(BASE_URL)
                .build();
    }

    @Override
    public String sourceName() {
        return SOURCE_NAME;
    }

    /**
     * Queries FEMA NFHL for the flood zone at the given point. Falls back to an
     * "unavailable" row if the circuit is open or the API call fails.
     */
    @Override
    @CircuitBreaker(name = "fema", fallbackMethod = "lookupFallback")
    public List<PerilExposure> lookup(String address, GeoPoint point, String occupancy) {
        if (point == null) {
            log.warn("FEMA lookup skipped — no GeoPoint for address '{}'", address);
            return unavailable();
        }

        log.debug("Querying FEMA NFHL for ({}, {})", point.lat(), point.lon());

        @SuppressWarnings("unchecked")
        Map<String, Object> response = restClient.get()
                .uri(uriBuilder -> uriBuilder
                        .queryParam("geometry", point.lon() + "," + point.lat())
                        .queryParam("geometryType", "esriGeometryPoint")
                        .queryParam("inSR", "4326")
                        .queryParam("spatialRel", "esriSpatialRelIntersects")
                        .queryParam("outFields", "FLD_ZONE")
                        .queryParam("returnGeometry", "false")
                        .queryParam("f", "json")
                        .build())
                .retrieve()
                .body(Map.class);

        String floodZone = extractFloodZone(response);
        log.debug("FEMA NFHL returned flood zone '{}' for ({}, {})", floodZone, point.lat(), point.lon());

        return List.of(buildExposure(floodZone));
    }

    // -------------------------------------------------------------------------
    // Resilience4J fallback — must have same return type + appended Exception param
    // -------------------------------------------------------------------------

    @SuppressWarnings("unused") // called reflectively by Resilience4J
    List<PerilExposure> lookupFallback(String address, GeoPoint point, String occupancy, Exception ex) {
        log.warn("FEMA NFHL circuit open or call failed for address '{}' — returning unavailable. Cause: {}",
                address, ex.getMessage());
        return unavailable();
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private String extractFloodZone(Map<String, Object> response) {
        if (response == null) {
            return "UNKNOWN";
        }
        try {
            @SuppressWarnings("unchecked")
            java.util.List<Map<String, Object>> features =
                    (java.util.List<Map<String, Object>>) response.get("features");

            if (features == null || features.isEmpty()) {
                return "X"; // no feature intersected → treated as minimal hazard
            }

            @SuppressWarnings("unchecked")
            Map<String, Object> attrs = (Map<String, Object>) features.get(0).get("attributes");
            if (attrs == null) {
                return "UNKNOWN";
            }

            Object zone = attrs.get("FLD_ZONE");
            return zone != null ? zone.toString().toUpperCase().trim() : "UNKNOWN";

        } catch (ClassCastException | NullPointerException e) {
            log.warn("FEMA response parse error: {}", e.getMessage());
            return "UNKNOWN";
        }
    }

    private PerilExposure buildExposure(String floodZone) {
        return switch (floodZone) {
            case "VE", "V" -> PerilExposure.builder()
                    .peril("flood")
                    .severity("severe")
                    .score(85)
                    .rationale("Coastal high-hazard flood zone " + floodZone + " (FEMA NFHL)")
                    .source(SOURCE_NAME)
                    .build();
            case "A", "AE", "AO", "AH" -> PerilExposure.builder()
                    .peril("flood")
                    .severity("moderate")
                    .score(65)
                    .rationale("Special flood hazard area zone " + floodZone + " (FEMA NFHL)")
                    .source(SOURCE_NAME)
                    .build();
            default -> PerilExposure.builder()
                    .peril("flood")
                    .severity("low")
                    .score(20)
                    .rationale("Minimal flood hazard zone " + floodZone + " (FEMA NFHL)")
                    .source(SOURCE_NAME)
                    .build();
        };
    }

    private List<PerilExposure> unavailable() {
        return List.of(PerilExposure.builder()
                .peril("flood")
                .severity("unknown")
                .score(0)
                .rationale("FEMA NFHL data unavailable")
                .source("unavailable")
                .build());
    }
}
