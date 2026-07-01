package com.uw.copilot.enrichment;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * Mock peril source for wildfire exposure.
 *
 * <p>Uses state abbreviation keyword matching on the address string to assign a wildfire
 * exposure tier. This is intentionally a mock — it will be replaced with a licensed
 * wildfire risk layer (e.g. USFS SILVIS, Verisk FireLine) when available.
 *
 * <p>Logic:
 * <ul>
 *   <li>Address contains a western US high-wildfire-risk state (CA, OR, WA, CO, AZ, NM,
 *       NV) → <b>moderate</b>, score 75</li>
 *   <li>All other addresses → <b>low</b>, score 15</li>
 * </ul>
 *
 * <p>No circuit breaker needed — no I/O is performed.
 *
 * <p>See docs/LLD.md §7.
 */
@Slf4j
@Component
public class MockWildfireAdapter implements PerilSource {

    private static final String SOURCE_NAME = "mocked";

    private static final Set<String> WILDFIRE_PRONE_STATES =
            Set.of("CA", "OR", "WA", "CO", "AZ", "NM", "NV");

    @Override
    public String sourceName() {
        return SOURCE_NAME;
    }

    @Override
    public List<PerilExposure> lookup(String address, GeoPoint point, String occupancy) {
        String upperAddress = address != null ? address.toUpperCase() : "";

        boolean isWildfireProne = WILDFIRE_PRONE_STATES.stream()
                .anyMatch(state -> containsStateToken(upperAddress, state));

        if (isWildfireProne) {
            log.debug("Wildfire mock: address '{}' matches wildfire-prone state — moderate", address);
            return List.of(PerilExposure.builder()
                    .peril("wildfire")
                    .severity("moderate")
                    .score(75)
                    .rationale("Address indicates wildfire-prone western state (mocked)")
                    .source(SOURCE_NAME)
                    .build());
        } else {
            log.debug("Wildfire mock: address '{}' — low exposure", address);
            return List.of(PerilExposure.builder()
                    .peril("wildfire")
                    .severity("low")
                    .score(15)
                    .rationale("Address not in high-wildfire-risk state (mocked)")
                    .source(SOURCE_NAME)
                    .build());
        }
    }

    /**
     * Checks whether the state abbreviation appears as a standalone token. Avoids
     * false positives such as "CO" matching "COLORADO" written out.
     */
    private boolean containsStateToken(String upperAddress, String state) {
        int idx = 0;
        while ((idx = upperAddress.indexOf(state, idx)) != -1) {
            boolean beforeOk = idx == 0 || !Character.isLetter(upperAddress.charAt(idx - 1));
            int end = idx + state.length();
            boolean afterOk = end >= upperAddress.length() || !Character.isLetter(upperAddress.charAt(end));
            if (beforeOk && afterOk) {
                return true;
            }
            idx++;
        }
        return false;
    }
}
