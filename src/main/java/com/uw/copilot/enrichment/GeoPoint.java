package com.uw.copilot.enrichment;

/**
 * Immutable latitude/longitude pair returned by the Nominatim geocoder.
 */
public record GeoPoint(double lat, double lon) {}
