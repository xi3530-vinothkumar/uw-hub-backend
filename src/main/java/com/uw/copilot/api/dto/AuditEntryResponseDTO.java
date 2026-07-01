package com.uw.copilot.api.dto;

import com.uw.copilot.submission.AuditEntry;

import java.util.UUID;

/**
 * Read-only projection of an audit_entries row.
 */
public record AuditEntryResponseDTO(
        UUID id,
        String factor,
        String impact,
        String explanation
) {
    public static AuditEntryResponseDTO from(AuditEntry ae) {
        return new AuditEntryResponseDTO(ae.getId(), ae.getFactor(), ae.getImpact(), ae.getExplanation());
    }
}
