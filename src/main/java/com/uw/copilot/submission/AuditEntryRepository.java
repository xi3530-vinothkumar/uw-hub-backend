package com.uw.copilot.submission;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/**
 * Spring Data repository for {@link AuditEntry} rows.
 * Audit entries are append-only — one row per scoring factor per decision version.
 */
public interface AuditEntryRepository extends JpaRepository<AuditEntry, UUID> {

    List<AuditEntry> findByDecisionId(UUID decisionId);
}
