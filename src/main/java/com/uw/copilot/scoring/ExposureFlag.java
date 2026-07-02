package com.uw.copilot.scoring;

/**
 * Structured exposure flag emitted by the rules engine.
 *
 * @param code     machine-readable identifier (e.g. "NO_PHOTO_HAZARDOUS_OCCUPANCY")
 * @param severity "info" | "warning" | "error"
 * @param message  human-readable description for the underwriter
 */
public record ExposureFlag(String code, String severity, String message) {}
