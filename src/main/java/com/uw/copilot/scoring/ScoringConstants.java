package com.uw.copilot.scoring;

import org.springframework.context.annotation.Configuration;

import java.util.Set;

/**
 * Centralized scoring constants for the deterministic rules engine.
 * All weights, thresholds, and lookup sets live here so that retuning
 * requires no structural change and scores remain reproducible per config.
 * See docs/HLD.md §12.
 */
@Configuration
public class ScoringConstants {

    // ── Baseline ──────────────────────────────────────────────────────────────
    public static final int BASELINE = 20;

    // ── Gate thresholds ───────────────────────────────────────────────────────
    public static final double MIN_CONFIDENCE = 0.60;
    public static final int SEVERE_PERIL_THRESHOLD = 80;

    // ── Band thresholds (inclusive upper bound) ───────────────────────────────
    public static final int ACCEPT_MAX = 39;
    public static final int REFER_MAX  = 69;
    // scores above REFER_MAX → Decline

    // ── Peril weights ─────────────────────────────────────────────────────────
    public static final double GOVERNING_PERIL_WEIGHT  = 0.30;
    public static final double SECONDARY_PERIL_WEIGHT  = 0.10;
    public static final int    SECONDARY_PERIL_MIN_SCORE = 60;

    // ── Condition weight ──────────────────────────────────────────────────────
    public static final double CONDITION_WEIGHT = 0.15;

    // ── Critical fields (used in low-confidence gate) ─────────────────────────
    public static final Set<String> CRITICAL_FIELDS = Set.of(
            "address",
            "construction_type",
            "occupancy",
            "year_built",
            "total_insured_value"
    );

    // ── Hazardous occupancy keywords (lowercase, substring match) ─────────────
    public static final Set<String> HAZARDOUS_OCCUPANCIES = Set.of(
            "restaurant",
            "commercial cooking",
            "auto repair",
            "body shop",
            "woodworking",
            "spray",
            "finishing",
            "flammable",
            "chemical storage",
            "plastics",
            "foam",
            "cannabis",
            "solvent",
            "dry cleaning",
            "welding",
            "hot work"
    );

    // ── Construction class points ─────────────────────────────────────────────
    public static final int CONSTRUCTION_FIRE_RESISTIVE        = 0;
    public static final int CONSTRUCTION_NON_COMBUSTIBLE       = 0;
    public static final int CONSTRUCTION_MASONRY_NON_COMBUSTIBLE = 4;
    public static final int CONSTRUCTION_JOISTED_MASONRY       = 8;
    public static final int CONSTRUCTION_FRAME                 = 15;
    public static final int CONSTRUCTION_UNKNOWN               = 8; // conservative default

    // ── Year built age-band points ────────────────────────────────────────────
    public static final int YEAR_BUILT_0_TO_10   = 0;
    public static final int YEAR_BUILT_11_TO_30  = 5;
    public static final int YEAR_BUILT_31_TO_50  = 10;
    public static final int YEAR_BUILT_OVER_50   = 15;
    public static final int YEAR_BUILT_UNKNOWN   = 10;

    // ── Roof age-band points ──────────────────────────────────────────────────
    public static final int ROOF_AGE_0_TO_5    = 0;
    public static final int ROOF_AGE_6_TO_15   = 5;
    public static final int ROOF_AGE_16_TO_20  = 10;
    public static final int ROOF_AGE_OVER_20   = 18;
    public static final int ROOF_AGE_UNKNOWN   = 10;

    // ── Occupancy hazard tier points ──────────────────────────────────────────
    public static final int OCCUPANCY_LOW       = 0;
    public static final int OCCUPANCY_MODERATE  = 6;
    public static final int OCCUPANCY_ELEVATED  = 12;
    public static final int OCCUPANCY_HAZARDOUS = 20;

    // ── Protection credits (negative = risk reducer) ──────────────────────────
    public static final int SPRINKLER_FULL    = -12;
    public static final int SPRINKLER_PARTIAL = -6;
    public static final int SPRINKLER_NONE    = 0;

    public static final int ALARM_CENTRAL = -4;
    public static final int ALARM_LOCAL   = 0;
}
