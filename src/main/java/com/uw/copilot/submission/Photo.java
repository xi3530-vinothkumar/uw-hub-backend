package com.uw.copilot.submission;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Entity
@Table(name = "photos")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Photo {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "submission_id", nullable = false)
    private Submission submission;

    @Column(name = "image_ref", nullable = false, columnDefinition = "TEXT")
    private String imageRef;

    @Column(name = "analysis_status", nullable = false, length = 12)
    @Builder.Default
    private String analysisStatus = "PENDING";

    @Column(name = "condition_score")
    private Integer conditionScore;

    @Column(name = "summary", columnDefinition = "TEXT")
    private String summary;
}
