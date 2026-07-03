package com.uw.copilot.scoring;

import com.uw.copilot.enrichment.PerilExposure;
import com.uw.copilot.submission.Photo;
import org.springframework.stereotype.Component;

import java.time.Year;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic rules engine (E1 + E2).
 *
 * <p>{@link #evaluate} is a pure function: same inputs + same {@link ScoringConstants}
 * always produces an identical {@link ScoringResult}. There is no I/O, no Spring bean
 * injection beyond the constants, and no side effects.
 *
 * <p>Algorithm: docs/HLD.md §12, pseudocode: docs/LLD.md §6.
 */
@Component
public class RulesEngine {

    private final ScoringConstants c;

    public RulesEngine(ScoringConstants c) {
        this.c = c;
    }

    /**
     * Evaluate risk for a submission.
     *
     * @param profile     COPE fields keyed by field name (lowercase snake_case).
     *                    May contain {@code confidence_{fieldname}} keys for the
     *                    low-confidence gate (e.g. {@code confidence_construction_type=0.45}).
     * @param confidences per-field confidences keyed by critical-field name; may be null or empty.
     *                    Checked against {@link ScoringConstants#CRITICAL_FIELDS} for the gate.
     * @param perils      enriched peril exposures; may be null or empty.
     * @param photos      analysed photos; may be null or empty (condition factor excluded).
     * @return {@link ScoringResult} — score, recommendation, full audit trail, exposure flags.
     * @throws IllegalStateException if TIV is missing (triggers FAILED_SCORING).
     */
    public ScoringResult evaluate(
            Map<String, String> profile,
            Map<String, Double> confidences,
            List<PerilExposure> perils,
            List<Photo> photos) {

        // ── Prerequisite gate: TIV must be present ───────────────────────────
        String tiv = profile.get("total_insured_value");
        if (tiv == null || tiv.isBlank()) {
            throw new IllegalStateException("Missing TIV: cannot score submission without total_insured_value");
        }

        List<AuditEntryDTO> audit = new ArrayList<>();
        List<ExposureFlag> flags = new ArrayList<>();
        int score = ScoringConstants.BASELINE;

        // ── (a) Construction class ───────────────────────────────────────────
        int constructionPoints = constructionClassPoints(profile.get("construction_type"));
        score += constructionPoints;
        audit.add(new AuditEntryDTO(
                "Construction class",
                formatImpact(constructionPoints),
                "Construction type: " + nvl(profile.get("construction_type"), "unknown")));

        // ── (b) Year built ────────────────────────────────────────────────────
        int yearBuiltPoints = yearBuiltPoints(profile.get("year_built"));
        score += yearBuiltPoints;
        audit.add(new AuditEntryDTO(
                "Construction year built",
                formatImpact(yearBuiltPoints),
                "Year built: " + nvl(profile.get("year_built"), "unknown")));

        // ── (c) Roof age ──────────────────────────────────────────────────────
        String roofAgeRaw = profile.get("roof_age") != null
                ? profile.get("roof_age")
                : profile.get("roof_age_years");
        int roofAgePoints = roofAgePoints(roofAgeRaw);
        score += roofAgePoints;
        audit.add(new AuditEntryDTO(
                "Construction roof age",
                formatImpact(roofAgePoints),
                "Roof age (years): " + nvl(roofAgeRaw, "unknown")));

        // ── (d) Occupancy hazard tier ─────────────────────────────────────────
        String occupancy = nvl(profile.get("occupancy_type"), "").toLowerCase();
        int occupancyPoints = occupancyPoints(occupancy);
        score += occupancyPoints;

        boolean isHazardous = (occupancyPoints == ScoringConstants.OCCUPANCY_HAZARDOUS);
        if (isHazardous && (photos == null || photos.isEmpty())) {
            flags.add(new ExposureFlag(
                    "NO_PHOTO_HAZARDOUS_OCCUPANCY",
                    "warning",
                    "Hazardous occupancy (" + occupancy + ") with no photo — manual inspection recommended"));
        }
        audit.add(new AuditEntryDTO(
                "Occupancy hazard tier",
                formatImpact(occupancyPoints),
                "Occupancy: " + nvl(profile.get("occupancy_type"), "unknown")));

        // ── (e) Sprinkler credit ──────────────────────────────────────────────
        int sprinklerPoints = sprinklerPoints(profile.get("sprinklers"));
        score += sprinklerPoints;
        audit.add(new AuditEntryDTO(
                "Protection sprinkler",
                formatImpact(sprinklerPoints),
                "Sprinkler system: " + nvl(profile.get("sprinklers"), "none/unknown")));

        // ── (f) Alarm credit ──────────────────────────────────────────────────
        String alarmRaw = profile.get("alarm_type") != null
                ? profile.get("alarm_type")
                : profile.get("alarm");
        int alarmPoints = alarmPoints(alarmRaw);
        score += alarmPoints;
        audit.add(new AuditEntryDTO(
                "Protection alarm",
                formatImpact(alarmPoints),
                "Alarm: " + nvl(alarmRaw, "none/unknown")));

        // ── (g) Perils ─────────────────────────────────────────────────────────
        List<PerilExposure> sortedPerils = sortedPerils(perils);
        if (!sortedPerils.isEmpty()) {
            PerilExposure governing = sortedPerils.get(0);
            int governingPoints = (int) Math.round(governing.getScore() * ScoringConstants.GOVERNING_PERIL_WEIGHT);
            score += governingPoints;
            audit.add(new AuditEntryDTO(
                    "Exposure governing peril",
                    formatImpact(governingPoints),
                    "Governing peril: " + governing.getPeril() + " (score=" + governing.getScore() + ")"
                            + " × " + ScoringConstants.GOVERNING_PERIL_WEIGHT));

            if (sortedPerils.size() >= 2) {
                PerilExposure secondary = sortedPerils.get(1);
                if (secondary.getScore() >= ScoringConstants.SECONDARY_PERIL_MIN_SCORE) {
                    int secondaryPoints = (int) Math.round(secondary.getScore() * ScoringConstants.SECONDARY_PERIL_WEIGHT);
                    score += secondaryPoints;
                    audit.add(new AuditEntryDTO(
                            "Exposure secondary peril",
                            formatImpact(secondaryPoints),
                            "Secondary peril: " + secondary.getPeril() + " (score=" + secondary.getScore() + ")"
                                    + " × " + ScoringConstants.SECONDARY_PERIL_WEIGHT));
                }
            }
        }

        // ── (g.2) Peril-data-unavailable flags ────────────────────────────────
        // One PERIL_DATA_UNAVAILABLE warning per *distinct* peril whose source is
        // "unavailable" (case-insensitive, null-safe). FLAG ONLY — score/band unchanged.
        if (!sortedPerils.isEmpty()) {
            Set<String> unavailablePerils = new LinkedHashSet<>();
            for (PerilExposure p : sortedPerils) {
                if ("unavailable".equalsIgnoreCase(p.getSource())) {
                    unavailablePerils.add(p.getPeril());
                }
            }
            for (String unavailablePeril : unavailablePerils) {
                flags.add(new ExposureFlag(
                        "PERIL_DATA_UNAVAILABLE",
                        "warning",
                        "Peril data unavailable for: " + unavailablePeril));
            }
        }

        // ── (h) Condition — photo ──────────────────────────────────────────────
        if (photos != null && !photos.isEmpty()) {
            int maxCondition = photos.stream()
                    .filter(p -> p.getConditionScore() != null)
                    .mapToInt(Photo::getConditionScore)
                    .max()
                    .orElse(-1);

            if (maxCondition >= 0) {
                int conditionPoints = (int) Math.round(maxCondition * ScoringConstants.CONDITION_WEIGHT);
                score += conditionPoints;
                audit.add(new AuditEntryDTO(
                        "Condition photo assessment",
                        formatImpact(conditionPoints),
                        "Max condition score across photos: " + maxCondition
                                + " × " + ScoringConstants.CONDITION_WEIGHT));
            } else {
                audit.add(new AuditEntryDTO(
                        "Condition photo assessment",
                        "+0",
                        "Photos present but no condition scores available — excluded (0)"));
            }
        } else {
            audit.add(new AuditEntryDTO(
                    "Condition photo assessment",
                    "+0",
                    "No photos — condition factor excluded (0)"));
        }

        // ── (i) Clamp ─────────────────────────────────────────────────────────
        score = Math.max(0, Math.min(100, score));

        // ── (j) Initial band ──────────────────────────────────────────────────
        String band = bandFor(score);

        // ── GATES ─────────────────────────────────────────────────────────────

        // (k) Severe-peril gate
        if (sortedPerils.stream().anyMatch(p -> p.getScore() >= ScoringConstants.SEVERE_PERIL_THRESHOLD)) {
            String prevBand = band;
            band = raiseBand(band, "Refer");
            String gateFired = band.equals(prevBand)
                    ? "gate check: band already " + prevBand
                    : "gate raised band from " + prevBand + " to " + band;
            audit.add(new AuditEntryDTO(
                    "Gate: severe peril",
                    "[gate]",
                    "Severe peril detected (score ≥ " + ScoringConstants.SEVERE_PERIL_THRESHOLD + ") — " + gateFired));
        }

        // (l) Low-confidence gate
        boolean lowConfidenceTriggered = false;
        StringBuilder lowConfFields = new StringBuilder();
        for (String field : ScoringConstants.CRITICAL_FIELDS) {
            double conf = resolveConfidence(field, profile, confidences);
            boolean overridden = isOverridden(field, profile);
            if (conf < ScoringConstants.MIN_CONFIDENCE && !overridden) {
                lowConfidenceTriggered = true;
                if (lowConfFields.length() > 0) lowConfFields.append(", ");
                lowConfFields.append(field).append("(").append(String.format("%.2f", conf)).append(")");
            }
        }
        if (lowConfidenceTriggered) {
            String prevBand = band;
            band = raiseBand(band, "Refer");
            String gateFired = band.equals(prevBand)
                    ? "gate check: band already " + prevBand
                    : "gate raised band from " + prevBand + " to " + band;
            audit.add(new AuditEntryDTO(
                    "Gate: low confidence",
                    "[gate]",
                    "Low confidence on critical field(s): " + lowConfFields + " — " + gateFired));
        }

        return new ScoringResult(score, band, List.copyOf(audit), List.copyOf(flags));
    }

    // ── Factor helpers ────────────────────────────────────────────────────────

    private int constructionClassPoints(String raw) {
        if (raw == null) return ScoringConstants.CONSTRUCTION_UNKNOWN;
        String lower = raw.toLowerCase().trim();
        if (lower.contains("fire resistive") || lower.equals("fire-resistive")
                || lower.contains("non-combustible") || lower.contains("non combustible")) {
            return ScoringConstants.CONSTRUCTION_NON_COMBUSTIBLE;
        }
        if (lower.contains("masonry non-combustible") || lower.contains("masonry non combustible")
                || (lower.contains("masonry") && lower.contains("non"))) {
            return ScoringConstants.CONSTRUCTION_MASONRY_NON_COMBUSTIBLE;
        }
        if (lower.contains("joisted masonry")) {
            return ScoringConstants.CONSTRUCTION_JOISTED_MASONRY;
        }
        if (lower.equals("masonry")) {
            return ScoringConstants.CONSTRUCTION_MASONRY_NON_COMBUSTIBLE;
        }
        if (lower.contains("frame") || lower.contains("wood frame")) {
            return ScoringConstants.CONSTRUCTION_FRAME;
        }
        return ScoringConstants.CONSTRUCTION_UNKNOWN;
    }

    private int yearBuiltPoints(String raw) {
        if (raw == null || raw.isBlank()) return ScoringConstants.YEAR_BUILT_UNKNOWN;
        try {
            int yearBuilt = Integer.parseInt(raw.trim());
            int currentYear = Year.now().getValue();
            int age = currentYear - yearBuilt;
            if (age <= 0)  return ScoringConstants.YEAR_BUILT_0_TO_10;
            if (age <= 10) return ScoringConstants.YEAR_BUILT_0_TO_10;
            if (age <= 30) return ScoringConstants.YEAR_BUILT_11_TO_30;
            if (age <= 50) return ScoringConstants.YEAR_BUILT_31_TO_50;
            return ScoringConstants.YEAR_BUILT_OVER_50;
        } catch (NumberFormatException e) {
            return ScoringConstants.YEAR_BUILT_UNKNOWN;
        }
    }

    private int roofAgePoints(String raw) {
        if (raw == null || raw.isBlank()) return ScoringConstants.ROOF_AGE_UNKNOWN;
        try {
            int age = Integer.parseInt(raw.trim());
            if (age <= 5)  return ScoringConstants.ROOF_AGE_0_TO_5;
            if (age <= 15) return ScoringConstants.ROOF_AGE_6_TO_15;
            if (age <= 20) return ScoringConstants.ROOF_AGE_16_TO_20;
            return ScoringConstants.ROOF_AGE_OVER_20;
        } catch (NumberFormatException e) {
            return ScoringConstants.ROOF_AGE_UNKNOWN;
        }
    }

    private int occupancyPoints(String lower) {
        // Check hazardous first (most specific)
        for (String keyword : ScoringConstants.HAZARDOUS_OCCUPANCIES) {
            if (lower.contains(keyword)) {
                return ScoringConstants.OCCUPANCY_HAZARDOUS;
            }
        }
        // Elevated
        if (lower.contains("manufacturing") || lower.contains("garage")) {
            return ScoringConstants.OCCUPANCY_ELEVATED;
        }
        // Moderate
        if (lower.contains("warehouse") || lower.contains("storage") || lower.contains("industrial")) {
            return ScoringConstants.OCCUPANCY_MODERATE;
        }
        // Low (office, retail, apartment, hotel, church, and other benign)
        return ScoringConstants.OCCUPANCY_LOW;
    }

    private int sprinklerPoints(String raw) {
        if (raw == null) return ScoringConstants.SPRINKLER_NONE;
        String lower = raw.toLowerCase().trim();
        if (lower.contains("full") || lower.equals("yes") || lower.contains("nfpa-13") || lower.contains("nfpa 13")) {
            return ScoringConstants.SPRINKLER_FULL;
        }
        if (lower.contains("partial")) {
            return ScoringConstants.SPRINKLER_PARTIAL;
        }
        return ScoringConstants.SPRINKLER_NONE;
    }

    private int alarmPoints(String raw) {
        if (raw == null) return ScoringConstants.ALARM_LOCAL;
        String lower = raw.toLowerCase().trim();
        if (lower.contains("central station") || lower.contains("central") || lower.contains("monitored")) {
            return ScoringConstants.ALARM_CENTRAL;
        }
        return ScoringConstants.ALARM_LOCAL;
    }

    // ── Band helpers ──────────────────────────────────────────────────────────

    private String bandFor(int score) {
        if (score <= ScoringConstants.ACCEPT_MAX) return "Accept";
        if (score <= ScoringConstants.REFER_MAX)  return "Refer";
        return "Decline";
    }

    /**
     * Gates only raise the band, never lower it.
     * Order: Accept < Refer < Decline.
     */
    private String raiseBand(String current, String minimum) {
        int currentOrd = bandOrdinal(current);
        int minimumOrd = bandOrdinal(minimum);
        return currentOrd >= minimumOrd ? current : minimum;
    }

    private int bandOrdinal(String band) {
        return switch (band) {
            case "Accept"  -> 0;
            case "Refer"   -> 1;
            case "Decline" -> 2;
            default        -> 0;
        };
    }

    // ── Confidence resolution ─────────────────────────────────────────────────

    /**
     * Resolves the confidence for a critical field.
     * Priority: explicit {@code confidences} map → {@code confidence_{field}} in profile
     * → 1.0 (assume full confidence if no data, avoids false positives on missing fields).
     */
    private double resolveConfidence(String field, Map<String, String> profile, Map<String, Double> confidences) {
        if (confidences != null && confidences.containsKey(field)) {
            return confidences.get(field);
        }
        String key = "confidence_" + field;
        String raw = profile.get(key);
        if (raw != null && !raw.isBlank()) {
            try {
                return Double.parseDouble(raw.trim());
            } catch (NumberFormatException ignored) {
                // fall through
            }
        }
        return 1.0; // no confidence data → assume fully confident
    }

    private boolean isOverridden(String field, Map<String, String> profile) {
        String key = "overridden_" + field;
        return "true".equalsIgnoreCase(profile.get(key));
    }

    // ── Utility ───────────────────────────────────────────────────────────────

    private List<PerilExposure> sortedPerils(List<PerilExposure> perils) {
        if (perils == null || perils.isEmpty()) return List.of();
        return perils.stream()
                .sorted(Comparator.comparingInt(PerilExposure::getScore).reversed())
                .toList();
    }

    private String formatImpact(int points) {
        return points >= 0 ? "+" + points : String.valueOf(points);
    }

    private String nvl(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value;
    }
}
