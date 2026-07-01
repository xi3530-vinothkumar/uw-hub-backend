package com.uw.copilot.enrichment;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.ratelimiter.annotation.RateLimiter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Geocodes a free-text address to a lat/lon via the Nominatim OpenStreetMap API.
 *
 * <p>Guards:
 * <ul>
 *   <li>Resilience4J {@code @CircuitBreaker(name="nominatim")} — trips after failures,
 *       half-open probe after 30 s.</li>
 *   <li>Resilience4J {@code @RateLimiter(name="nominatim")} — enforces the OSM usage
 *       policy of at most 1 request/second.</li>
 *   <li>Fallback: {@link #geocodeFallback} returns {@link Optional#empty()} so callers
 *       degrade gracefully (keyword-only enrichment).</li>
 * </ul>
 *
 * <p>The {@code User-Agent} header is set per the Nominatim usage policy.
 */
@Slf4j
@Component
public class NominatimGeocoder {

    private static final String BASE_URL = "https://nominatim.openstreetmap.org";

    private final RestClient restClient;

    public NominatimGeocoder(
            RestClient.Builder restClientBuilder,
            @Value("${uw.enrichment.nominatim-user-agent}") String userAgent) {

        this.restClient = restClientBuilder
                .baseUrl(BASE_URL)
                .defaultHeader(HttpHeaders.USER_AGENT, userAgent)
                .build();
    }

    /**
     * Geocodes the given address string.
     *
     * @param address free-text address (e.g. "123 Main St, Springfield, IL 62701")
     * @return lat/lon or empty when the address cannot be resolved or Nominatim is unavailable
     */
    @CircuitBreaker(name = "nominatim", fallbackMethod = "geocodeFallback")
    @RateLimiter(name = "nominatim")
    public Optional<GeoPoint> geocode(String address) {
        log.debug("Geocoding address via Nominatim: {}", address);

        List<Map<String, Object>> results = restClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/search")
                        .queryParam("q", address)
                        .queryParam("format", "json")
                        .queryParam("limit", "1")
                        .build())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});

        if (results == null || results.isEmpty()) {
            log.warn("Nominatim returned no results for address: {}", address);
            return Optional.empty();
        }

        Map<String, Object> first = results.get(0);
        try {
            double lat = Double.parseDouble((String) first.get("lat"));
            double lon = Double.parseDouble((String) first.get("lon"));
            log.debug("Geocoded '{}' → ({}, {})", address, lat, lon);
            return Optional.of(new GeoPoint(lat, lon));
        } catch (NumberFormatException | ClassCastException | NullPointerException e) {
            log.warn("Nominatim response missing lat/lon for address '{}': {}", address, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Fallback invoked by Resilience4J when the circuit is open or the rate-limiter
     * rejects the call. Returns empty so the enrichment step degrades to keyword-only.
     */
    @SuppressWarnings("unused") // called reflectively by Resilience4J
    Optional<GeoPoint> geocodeFallback(String address, Exception e) {
        log.warn("Nominatim geocoding unavailable for address '{}' — using keyword fallback. Reason: {}",
                address, e.getMessage());
        return Optional.empty();
    }
}
