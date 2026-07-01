package com.uw.copilot.submission;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(
    name = "decisions",
    uniqueConstraints = @UniqueConstraint(columnNames = {"submission_id", "version"})
)
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Decision {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "submission_id", nullable = false)
    private Submission submission;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "is_current", nullable = false)
    @Builder.Default
    private boolean isCurrent = true;

    @Column(name = "composite_score", nullable = false)
    private int compositeScore;

    @Column(name = "recommendation", nullable = false, length = 8)
    private String recommendation;

    @Column(name = "narrative", columnDefinition = "TEXT")
    private String narrative;

    @Column(name = "narrative_source", length = 20)
    private String narrativeSource;

    @Column(name = "pricing_guidance", columnDefinition = "TEXT")
    private String pricingGuidance;

    @Column(name = "exposure_flags", columnDefinition = "jsonb")
    private String exposureFlags;

    @Column(name = "review_status", nullable = false, length = 16)
    @Builder.Default
    private String reviewStatus = "AI_PROPOSED";

    @Column(name = "approved_by")
    private String approvedBy;

    @Column(name = "approved_at")
    private OffsetDateTime approvedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = OffsetDateTime.now();
    }
}
