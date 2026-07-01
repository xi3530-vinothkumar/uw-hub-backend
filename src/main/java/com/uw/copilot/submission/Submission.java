package com.uw.copilot.submission;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "submissions")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Submission {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;

    @Column(name = "raw_text", nullable = false, columnDefinition = "TEXT")
    private String rawText;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    @Builder.Default
    private SubmissionStatus status = SubmissionStatus.DRAFT;

    @Column(name = "failure_reason", columnDefinition = "TEXT")
    private String failureReason;

    @Column(name = "last_activity_at", nullable = false)
    private OffsetDateTime lastActivityAt;

    /**
     * Express-path flag: when true the orchestration service skips the human
     * COPE review step (REVIEW_SKIPPED) and proceeds automatically.
     * Set by POST /submissions/{id}/evaluate. Never auto-approves the decision.
     */
    @Column(name = "express_path", nullable = false)
    @Builder.Default
    private boolean expressPath = false;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        this.createdAt = now;
        this.updatedAt = now;
        this.lastActivityAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        OffsetDateTime now = OffsetDateTime.now();
        this.updatedAt = now;
        this.lastActivityAt = now;
    }
}
