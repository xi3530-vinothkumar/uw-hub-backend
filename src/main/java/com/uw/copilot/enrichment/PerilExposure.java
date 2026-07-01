package com.uw.copilot.enrichment;

import com.uw.copilot.submission.Submission;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Entity
@Table(name = "peril_exposures")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PerilExposure {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "submission_id", nullable = false)
    private Submission submission;

    @Column(name = "peril", nullable = false, columnDefinition = "TEXT")
    private String peril;

    @Column(name = "severity", nullable = false, length = 12)
    private String severity;

    @Column(name = "score", nullable = false)
    private int score;

    @Column(name = "rationale", columnDefinition = "TEXT")
    private String rationale;

    @Column(name = "is_secondary", nullable = false)
    @Builder.Default
    private boolean isSecondary = false;

    @Column(name = "source", nullable = false, columnDefinition = "TEXT")
    private String source;
}
