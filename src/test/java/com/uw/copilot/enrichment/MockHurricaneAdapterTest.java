package com.uw.copilot.enrichment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link MockHurricaneAdapter}.
 *
 * <p>No Spring context; pure unit test. Verifies that the state-based keyword logic
 * correctly classifies hurricane-prone vs. non-prone addresses, that the contract
 * (peril name, source, score, severity) is met, and that null inputs are handled safely.
 */
class MockHurricaneAdapterTest {

    private MockHurricaneAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new MockHurricaneAdapter();
    }

    // -------------------------------------------------------------------------
    // sourceName contract
    // -------------------------------------------------------------------------

    @Test
    void sourceName_returnsMocked() {
        assertEquals("mocked", adapter.sourceName());
    }

    // -------------------------------------------------------------------------
    // Hurricane-prone states → severe
    // -------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {
            "1234 Main St, Miami, FL 33101",
            "500 Gulf Blvd, Houston, TX 77001",
            "800 Canal St, New Orleans, LA 70112",
            "200 Trade St, Charlotte, NC 28202",
            "100 King St, Charleston, SC 29401",
            "300 Peachtree St, Atlanta, GA 30308"
    })
    void lookup_hurricanePronState_returnsSevereScore80(String address) {
        List<PerilExposure> result = adapter.lookup(address, null, "office");

        assertNotNull(result);
        assertEquals(1, result.size());
        PerilExposure exposure = result.get(0);
        assertEquals("hurricane", exposure.getPeril());
        assertEquals("severe", exposure.getSeverity());
        assertEquals(80, exposure.getScore());
        assertEquals("mocked", exposure.getSource());
    }

    // -------------------------------------------------------------------------
    // Non-hurricane-prone states → low
    // -------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {
            "100 Main St, Chicago, IL 60601",
            "500 Market St, San Francisco, CA 94105",
            "1 Microsoft Way, Redmond, WA 98052",
            "42 Broadway, New York, NY 10004"
    })
    void lookup_nonHurricanePronState_returnsLowScore25(String address) {
        List<PerilExposure> result = adapter.lookup(address, null, "warehouse");

        assertNotNull(result);
        assertEquals(1, result.size());
        PerilExposure exposure = result.get(0);
        assertEquals("hurricane", exposure.getPeril());
        assertEquals("low", exposure.getSeverity());
        assertEquals(25, exposure.getScore());
        assertEquals("mocked", exposure.getSource());
    }

    // -------------------------------------------------------------------------
    // GeoPoint is ignored (mock is keyword-based)
    // -------------------------------------------------------------------------

    @Test
    void lookup_geoPointPresent_doesNotChangeResult() {
        GeoPoint point = new GeoPoint(25.77, -80.19); // Miami coords
        // Address is non-hurricane, GeoPoint should have no bearing
        List<PerilExposure> withPoint    = adapter.lookup("100 Main St, Chicago, IL 60601", point, "office");
        List<PerilExposure> withoutPoint = adapter.lookup("100 Main St, Chicago, IL 60601", null, "office");

        assertEquals(withPoint.get(0).getScore(), withoutPoint.get(0).getScore());
    }

    // -------------------------------------------------------------------------
    // Null / empty address safety
    // -------------------------------------------------------------------------

    @Test
    void lookup_nullAddress_returnsLowExposure() {
        List<PerilExposure> result = adapter.lookup(null, null, null);

        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertEquals("hurricane", result.get(0).getPeril());
        assertEquals("low", result.get(0).getSeverity());
    }

    @Test
    void lookup_emptyAddress_returnsLowExposure() {
        List<PerilExposure> result = adapter.lookup("", null, null);

        assertNotNull(result);
        assertEquals("low", result.get(0).getSeverity());
    }

    // -------------------------------------------------------------------------
    // Word-boundary guard — "FLINT" must not match "FL"
    // -------------------------------------------------------------------------

    @Test
    void lookup_addressWithFlint_doesNotMatchFlState() {
        List<PerilExposure> result = adapter.lookup("200 Saginaw St, Flint, MI 48502", null, "industrial");

        assertEquals("low", result.get(0).getSeverity(),
                "FLINT should not be treated as FL (Florida) state token");
    }
}
