package com.uw.copilot.enrichment;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * Mock peril source for hurricane exposure.
 *
 * <p>Uses state abbreviation keyword matching on the address string to assign a hurricane
 * exposure tier. This is intentionally a mock — it will be replaced with a licensed CAT
 * model or real wind-hazard API when available (see ADR-0007 on swappable peril sources).
 *
 * <p>Logic:
 * <ul>
 *   <li>Address contains a Gulf Coast / Atlantic hurricane-prone state (FL, TX, LA, NC, SC,
 *       GA) → <b>severe</b>, score 80</li>
 *   <li>All other addresses → <b>low</b>, score 25</li>
 * </ul>
 *
 * <p>No circuit breaker is needed because no I/O is performed.
 *
 * <p>See docs/LLD.md §7.
 */
@Slf4j
@Component
public class MockHurricaneAdapter implements PerilSource {

    private static final String SOURCE_NAME = "mocked";

    private static final Set<String> HURRICANE_PRONE_STATES =
            Set.of("FL", "TX", "LA", "NC", "SC", "GA");

    @Override
    public String sourceName() {
        return SOURCE_NAME;
    }

    @Override
    public List<PerilExposure> lookup(String address, GeoPoint point, String occupancy) {
        String upperAddress = address != null ? address.toUpperCase() : "";

        boolean isHurricaneProne = HURRICANE_PRONE_STATES.stream()
                .anyMatch(state -> containsStateToken(upperAddress, state));

        if (isHurricaneProne) {
            log.debug("Hurricane mock: address '{}' matches hurricane-prone state — severe", address);
            return List.of(PerilExposure.builder()
                    .peril("hurricane")
                    .severity("severe")
                    .score(80)
                    .rationale("Address indicates hurricane-prone Gulf/Atlantic state (mocked)")
                    .source(SOURCE_NAME)
                    .build());
        } else {
            log.debug("Hurricane mock: address '{}' — low exposure", address);
            return List.of(PerilExposure.builder()
                    .peril("hurricane")
                    .severity("low")
                    .score(25)
                    .rationale("Address not in hurricane-prone state (mocked)")
                    .source(SOURCE_NAME)
                    .build());
        }
    }

    /**
     * Checks whether the given state abbreviation appears as a standalone token in the
     * address string. Uses simple word-boundary checks to avoid false positives (e.g.
     * "FLINT" matching "FL").
     */
    private boolean containsStateToken(String upperAddress, String state) {
        // Find all occurrences and verify each is surrounded by non-letter characters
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
