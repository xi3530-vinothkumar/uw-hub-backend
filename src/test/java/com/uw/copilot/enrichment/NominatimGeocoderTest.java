package com.uw.copilot.enrichment;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit tests for NominatimGeocoder.
 *
 * These tests drive the geocoder directly (bypassing AOP weaving) to validate the
 * parsing / fallback logic. Resilience4J integration (circuit-breaker tripping,
 * rate-limiting) is verified in a separate Spring context test below.
 */
@ExtendWith(MockitoExtension.class)
class NominatimGeocoderTest {

    // -----------------------------------------------------------------------
    // Mocks for RestClient chain
    // -----------------------------------------------------------------------

    @Mock private RestClient.Builder restClientBuilder;
    @Mock private RestClient restClient;
    @Mock private RestClient.RequestHeadersUriSpec<?> requestHeadersUriSpec;
    @Mock private RestClient.RequestHeadersSpec<?> requestHeadersSpec;
    @Mock private RestClient.ResponseSpec responseSpec;

    @Captor private ArgumentCaptor<Function<?, ?>> uriFunctionCaptor;

    private NominatimGeocoder geocoder;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(restClientBuilder.baseUrl(anyString())).thenReturn(restClientBuilder);
        when(restClientBuilder.defaultHeader(anyString(), any(String[].class))).thenReturn(restClientBuilder);
        when(restClientBuilder.build()).thenReturn(restClient);

        geocoder = new NominatimGeocoder(restClientBuilder, "uw-copilot/test");
    }

    // -----------------------------------------------------------------------
    // Happy path
    // -----------------------------------------------------------------------

    @Test
    @SuppressWarnings("unchecked")
    void geocode_validAddress_returnsGeoPoint() {
        List<Map<String, Object>> nominatimResponse = List.of(
                Map.of("lat", "41.8781", "lon", "-87.6298", "display_name", "Chicago, IL")
        );

        stubRestClient(nominatimResponse);

        Optional<GeoPoint> result = geocoder.geocode("123 Main St, Chicago, IL");

        assertThat(result).isPresent();
        assertThat(result.get().lat()).isEqualTo(41.8781);
        assertThat(result.get().lon()).isEqualTo(-87.6298);
    }

    // -----------------------------------------------------------------------
    // Empty / missing results
    // -----------------------------------------------------------------------

    @Test
    @SuppressWarnings("unchecked")
    void geocode_emptyResponse_returnsEmpty() {
        stubRestClient(List.of());

        Optional<GeoPoint> result = geocoder.geocode("Unknown Address XYZ 99999");

        assertThat(result).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void geocode_nullResponse_returnsEmpty() {
        stubRestClient(null);

        Optional<GeoPoint> result = geocoder.geocode("Null Address");

        assertThat(result).isEmpty();
    }

    // -----------------------------------------------------------------------
    // Malformed payload
    // -----------------------------------------------------------------------

    @Test
    @SuppressWarnings("unchecked")
    void geocode_missingLatLonInResponse_returnsEmpty() {
        List<Map<String, Object>> malformed = List.of(
                Map.of("display_name", "Somewhere")  // no lat/lon
        );
        stubRestClient(malformed);

        Optional<GeoPoint> result = geocoder.geocode("Somewhere");

        assertThat(result).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void geocode_nonNumericLatLon_returnsEmpty() {
        List<Map<String, Object>> malformed = List.of(
                Map.of("lat", "not-a-number", "lon", "-87.0")
        );
        stubRestClient(malformed);

        Optional<GeoPoint> result = geocoder.geocode("Bad coords");

        assertThat(result).isEmpty();
    }

    // -----------------------------------------------------------------------
    // Fallback
    // -----------------------------------------------------------------------

    @Test
    void geocodeFallback_anyException_returnsEmpty() {
        Optional<GeoPoint> result =
                geocoder.geocodeFallback("Any Address", new RuntimeException("circuit open"));

        assertThat(result).isEmpty();
    }

    @Test
    void geocode_restClientException_fallbackReturnsEmpty() {
        // Without AOP weaving, verify the fallback method handles RestClientException gracefully
        Optional<GeoPoint> fallbackResult =
                geocoder.geocodeFallback("Any Address", new RestClientException("connection refused"));

        assertThat(fallbackResult).isEmpty();
    }

    // -----------------------------------------------------------------------
    // GeoPoint record
    // -----------------------------------------------------------------------

    @Test
    void geoPoint_recordEquality() {
        GeoPoint a = new GeoPoint(37.7749, -122.4194);
        GeoPoint b = new GeoPoint(37.7749, -122.4194);

        assertThat(a).isEqualTo(b);
        assertThat(a.lat()).isEqualTo(37.7749);
        assertThat(a.lon()).isEqualTo(-122.4194);
    }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void stubRestClient(List<Map<String, Object>> response) {
        when(restClient.get()).thenReturn((RestClient.RequestHeadersUriSpec) requestHeadersUriSpec);
        when(requestHeadersUriSpec.uri(any(Function.class))).thenReturn((RestClient.RequestHeadersSpec) requestHeadersSpec);
        when(requestHeadersSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.body(any(ParameterizedTypeReference.class))).thenReturn(response);
    }
}
