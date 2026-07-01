package com.uw.copilot.submission;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Entity
@Table(name = "audit_entries")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AuditEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "decision_id", nullable = false)
    private Decision decision;

    @Column(name = "factor", nullable = false, columnDefinition = "TEXT")
    private String factor;

    @Column(name = "impact", nullable = false, columnDefinition = "TEXT")
    private String impact;

    @Column(name = "explanation", nullable = false, columnDefinition = "TEXT")
    private String explanation;
}
