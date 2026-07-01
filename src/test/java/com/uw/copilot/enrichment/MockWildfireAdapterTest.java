package com.uw.copilot.enrichment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link MockWildfireAdapter}.
 *
 * <p>Pure unit test — no Spring context. Verifies state-based scoring logic, PerilSource
 * contract, and null/edge-case safety.
 */
class MockWildfireAdapterTest {

    private MockWildfireAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new MockWildfireAdapter();
    }

    // -------------------------------------------------------------------------
    // sourceName contract
    // -------------------------------------------------------------------------

    @Test
    void sourceName_returnsMocked() {
        assertEquals("mocked", adapter.sourceName());
    }

    // -------------------------------------------------------------------------
    // Wildfire-prone states → moderate, score 75
    // -------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {
            "100 Hollywood Blvd, Los Angeles, CA 90028",
            "500 SW Broadway, Portland, OR 97205",
            "1 Pike Place, Seattle, WA 98101",
            "1600 Blake St, Denver, CO 80202",
            "200 E Jefferson St, Phoenix, AZ 85004",
            "500 Marquette Ave NW, Albuquerque, NM 87102",
            "3400 S Las Vegas Blvd, Las Vegas, NV 89109"
    })
    void lookup_wildfirePronState_returnsModerateScore75(String address) {
        List<PerilExposure> result = adapter.lookup(address, null, "retail");

        assertNotNull(result);
        assertEquals(1, result.size());
        PerilExposure exposure = result.get(0);
        assertEquals("wildfire", exposure.getPeril());
        assertEquals("moderate", exposure.getSeverity());
        assertEquals(75, exposure.getScore());
        assertEquals("mocked", exposure.getSource());
    }

    // -------------------------------------------------------------------------
    // Non-wildfire-prone states → low, score 15
    // -------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {
            "1 Main St, Miami, FL 33101",
            "100 State St, Chicago, IL 60601",
            "55 Water St, New York, NY 10041",
            "1600 Pennsylvania Ave, Washington, DC 20500"
    })
    void lookup_nonWildfirePronState_returnsLowScore15(String address) {
        List<PerilExposure> result = adapter.lookup(address, null, "office");

        assertNotNull(result);
        assertEquals(1, result.size());
        PerilExposure exposure = result.get(0);
        assertEquals("wildfire", exposure.getPeril());
        assertEquals("low", exposure.getSeverity());
        assertEquals(15, exposure.getScore());
        assertEquals("mocked", exposure.getSource());
    }

    // -------------------------------------------------------------------------
    // GeoPoint is ignored (mock is keyword-based)
    // -------------------------------------------------------------------------

    @Test
    void lookup_geoPointIgnored_resultDrivenByAddressOnly() {
        GeoPoint point = new GeoPoint(34.05, -118.24); // LA coords
        List<PerilExposure> withPoint    = adapter.lookup("100 State St, Chicago, IL 60601", point, null);
        List<PerilExposure> withoutPoint = adapter.lookup("100 State St, Chicago, IL 60601", null, null);

        assertEquals(withPoint.get(0).getScore(), withoutPoint.get(0).getScore());
        assertEquals("low", withPoint.get(0).getSeverity());
    }

    // -------------------------------------------------------------------------
    // Null / empty address safety
    // -------------------------------------------------------------------------

    @Test
    void lookup_nullAddress_returnsLowExposure() {
        List<PerilExposure> result = adapter.lookup(null, null, null);

        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertEquals("wildfire", result.get(0).getPeril());
        assertEquals("low", result.get(0).getSeverity());
    }

    @Test
    void lookup_emptyAddress_returnsLowExposure() {
        List<PerilExposure> result = adapter.lookup("", null, null);

        assertNotNull(result);
        assertEquals("low", result.get(0).getSeverity());
    }

    // -------------------------------------------------------------------------
    // Word-boundary guard — "COMA" must not match "CO"
    // -------------------------------------------------------------------------

    @Test
    void lookup_addressWithComaWord_doesNotMatchCoState() {
        List<PerilExposure> result = adapter.lookup("123 Commerce Blvd, Atlanta, GA 30301", null, "warehouse");

        // "CO" in "COMMERCE" should not trigger Colorado match
        assertEquals("low", result.get(0).getSeverity(),
                "'CO' in 'COMMERCE' should not match Colorado state token");
    }

    // -------------------------------------------------------------------------
    // NM in an address with "NM" abbreviation
    // -------------------------------------------------------------------------

    @Test
    void lookup_nmAbbreviationInAddress_returnsModerate() {
        List<PerilExposure> result = adapter.lookup("456 Rio Grande Blvd, Albuquerque, NM 87104", null, "industrial");

        assertEquals("moderate", result.get(0).getSeverity());
        assertEquals(75, result.get(0).getScore());
    }
}
