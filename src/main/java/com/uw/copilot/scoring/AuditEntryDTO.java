package com.uw.copilot.scoring;

/**
 * Immutable transfer object produced by the RulesEngine for each contributing factor.
 * Maps 1-to-1 to an {@code audit_entries} row once persisted by the orchestration layer.
 */
public record AuditEntryDTO(String factor, String impact, String explanation) {}
