package com.uw.copilot.enrichment;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/**
 * Peril source adapter for USGS Seismic Design Maps (ASCE 7-22).
 *
 * <p>Queries the USGS web service for the short-period spectral acceleration parameter
 * {@code Sds} and maps it to a seismic exposure score.
 *
 * <p>Score mapping based on {@code Sds} (ASCE 7-22 Seismic Design Category proxy):
 * <ul>
 *   <li>Sds &ge; 1.5 → <b>severe</b>, score 85 (SDC E/F range)</li>
 *   <li>Sds &ge; 0.75 → <b>moderate</b>, score 60 (SDC D range)</li>
 *   <li>Sds &ge; 0.25 → <b>low</b>, score 35 (SDC B/C range)</li>
 *   <li>Sds &lt; 0.25  → <b>minimal</b>, score 10 (SDC A range)</li>
 * </ul>
 *
 * <p>Circuit breaker named "usgs"; configure in application.yml under
 * {@code resilience4j.circuitbreaker.instances.usgs}. Fallback returns "unavailable".
 *
 * <p>See docs/LLD.md §7.
 */
@Slf4j
@Component
public class UsgsSeismicAdapter implements PerilSource {

    // Original URL double-redirects (https→http→https); use final destination directly.
    private static final String USGS_URL =
            "https://earthquake.usgs.gov/ws/building-codes/asce7-22/calculate";

    private static final String SOURCE_NAME = "USGS ASCE7";

    private final RestClient restClient;

    public UsgsSeismicAdapter(RestClient.Builder restClientBuilder) {
        this.restClient = restClientBuilder
                .baseUrl(USGS_URL)
                .build();
    }

    @Override
    public String sourceName() {
        return SOURCE_NAME;
    }

    /**
     * Queries USGS ASCE 7-22 Design Maps for the seismic parameter at the given point.
     */
    @Override
    @CircuitBreaker(name = "usgs", fallbackMethod = "lookupFallback")
    public List<PerilExposure> lookup(String address, GeoPoint point, String occupancy) {
        if (point == null) {
            log.warn("USGS seismic lookup skipped — no GeoPoint for address '{}'", address);
            return unavailable();
        }

        log.debug("Querying USGS ASCE7 seismic data for ({}, {})", point.lat(), point.lon());

        @SuppressWarnings("unchecked")
        Map<String, Object> response = restClient.get()
                .uri(uriBuilder -> uriBuilder
                        .queryParam("latitude", point.lat())
                        .queryParam("longitude", point.lon())
                        .queryParam("riskCategory", "II")
                        .queryParam("siteClass", "C")
                        .queryParam("title", "uw")
                        .build())
                .retrieve()
                .body(Map.class);

        double sds = extractSds(response);
        log.debug("USGS ASCE7 Sds={} for ({}, {})", sds, point.lat(), point.lon());

        return List.of(buildExposure(sds));
    }

    // -------------------------------------------------------------------------
    // Resilience4J fallback — must match signature + appended Exception param
    // -------------------------------------------------------------------------

    @SuppressWarnings("unused") // called reflectively by Resilience4J
    List<PerilExposure> lookupFallback(String address, GeoPoint point, String occupancy, Exception ex) {
        log.warn("USGS seismic circuit open or call failed for address '{}' — returning unavailable. Cause: {}",
                address, ex.getMessage());
        return unavailable();
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private double extractSds(Map<String, Object> response) {
        if (response == null) {
            return 0.0;
        }
        try {
            // USGS response: { "response": { "data": { "sds": <number>, ... }, ... } }
            @SuppressWarnings("unchecked")
            Map<String, Object> outerResponse = (Map<String, Object>) response.get("response");
            if (outerResponse == null) {
                return 0.0;
            }

            @SuppressWarnings("unchecked")
            Map<String, Object> data = (Map<String, Object>) outerResponse.get("data");
            if (data == null) {
                return 0.0;
            }

            Object sdsObj = data.get("sds");
            if (sdsObj instanceof Number) {
                return ((Number) sdsObj).doubleValue();
            }
            return 0.0;

        } catch (ClassCastException | NullPointerException e) {
            log.warn("USGS response parse error: {}", e.getMessage());
            return 0.0;
        }
    }

    private PerilExposure buildExposure(double sds) {
        if (sds >= 1.5) {
            return PerilExposure.builder()
                    .peril("earthquake")
                    .severity("severe")
                    .score(85)
                    .rationale(String.format("Sds=%.2f — high seismic demand (USGS ASCE7-22)", sds))
                    .source(SOURCE_NAME)
                    .build();
        } else if (sds >= 0.75) {
            return PerilExposure.builder()
                    .peril("earthquake")
                    .severity("moderate")
                    .score(60)
                    .rationale(String.format("Sds=%.2f — moderate seismic demand (USGS ASCE7-22)", sds))
                    .source(SOURCE_NAME)
                    .build();
        } else if (sds >= 0.25) {
            return PerilExposure.builder()
                    .peril("earthquake")
                    .severity("low")
                    .score(35)
                    .rationale(String.format("Sds=%.2f — low seismic demand (USGS ASCE7-22)", sds))
                    .source(SOURCE_NAME)
                    .build();
        } else {
            return PerilExposure.builder()
                    .peril("earthquake")
                    .severity("minimal")
                    .score(10)
                    .rationale(String.format("Sds=%.2f — minimal seismic demand (USGS ASCE7-22)", sds))
                    .source(SOURCE_NAME)
                    .build();
        }
    }

    private List<PerilExposure> unavailable() {
        return List.of(PerilExposure.builder()
                .peril("earthquake")
                .severity("unknown")
                .score(0)
                .rationale("USGS ASCE7 seismic data unavailable")
                .source("unavailable")
                .build());
    }
}
