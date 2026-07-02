package com.uw.copilot.scoring;

import java.util.List;

/**
 * Immutable output of the deterministic rules engine.
 *
 * <ul>
 *   <li>{@code score} — composite 0–100 (higher = riskier), clamped.</li>
 *   <li>{@code recommendation} — "Accept" | "Refer" | "Decline".</li>
 *   <li>{@code auditEntries} — one entry per contributing factor; fully reconstructs the score.</li>
 *   <li>{@code exposureFlags} — soft flags (e.g. hazardous occupancy with no photo); informational only.</li>
 * </ul>
 */
public record ScoringResult(
        int score,
        String recommendation,
        List<AuditEntryDTO> auditEntries,
        List<ExposureFlag> exposureFlags) {}
