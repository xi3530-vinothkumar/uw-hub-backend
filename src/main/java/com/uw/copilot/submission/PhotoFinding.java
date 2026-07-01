package com.uw.copilot.submission;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Entity
@Table(name = "photo_findings")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PhotoFinding {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "photo_id", nullable = false)
    private Photo photo;

    @Column(name = "label", nullable = false, columnDefinition = "TEXT")
    private String label;

    @Column(name = "severity", nullable = false, length = 12)
    private String severity;

    @Column(name = "detail", columnDefinition = "TEXT")
    private String detail;
}
