package com.uw.copilot.submission;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(
    name = "cope_profiles",
    uniqueConstraints = @UniqueConstraint(columnNames = {"submission_id", "field_name"})
)
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CopeProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "submission_id", nullable = false)
    private Submission submission;

    @Column(name = "field_name", nullable = false, length = 64)
    private String fieldName;

    @Column(name = "value", columnDefinition = "TEXT")
    private String value;

    @Column(name = "confidence", precision = 3, scale = 2)
    private BigDecimal confidence;

    @Column(name = "source_snippet", columnDefinition = "TEXT")
    private String sourceSnippet;

    @Column(name = "overridden_by_user", nullable = false)
    @Builder.Default
    private boolean overriddenByUser = false;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @PrePersist
    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = OffsetDateTime.now();
    }
}
