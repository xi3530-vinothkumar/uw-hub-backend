package com.uw.copilot.enrichment;

import java.util.List;

/**
 * Port (interface) for peril exposure data sources.
 *
 * <p>Implementations are adapters over real APIs (FEMA NFHL, USGS ASCE 7) or mocks
 * (hurricane, wildfire). The {@link EnrichmentService} depends on this interface only;
 * it never depends on a concrete adapter. Real vs. mocked is a configuration/bean detail.
 *
 * <p>See docs/LLD.md §7 and docs/HLD.md §5 (Peril &amp; Exposure Enrichment).
 */
public interface PerilSource {

    /**
     * Look up peril exposure for a property.
     *
     * @param address   free-text property address (may be used for state/keyword matching
     *                  when {@code point} is null or unavailable)
     * @param point     geocoded lat/lon; may be null when geocoding failed — implementations
     *                  must degrade gracefully (keyword fallback or return "unavailable")
     * @param occupancy occupancy description from the COPE profile; may be used by mocks
     *                  or real adapters that take occupancy into account
     * @return one or more {@link PerilExposure} rows (never null, never empty — return a
     *         single row with source="unavailable" on total failure)
     */
    List<PerilExposure> lookup(String address, GeoPoint point, String occupancy);

    /**
     * Short display name written to the {@code source} column of every exposure row
     * produced by this adapter (e.g. "FEMA NFHL", "USGS ASCE7", "mocked").
     */
    String sourceName();
}
