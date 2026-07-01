package com.uw.copilot.enrichment;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/**
 * Spring Data repository for {@link PerilExposure} rows.
 *
 * <p>All rows for a submission are written by {@link EnrichmentService} in a single
 * enrichment run. Query by {@code submissionId} is the primary read path (used by the
 * scoring engine and the API response assembler).
 */
public interface PerilExposureRepository extends JpaRepository<PerilExposure, UUID> {

    /**
     * Returns all peril exposure rows for the given submission, ordered by descending
     * score (governing peril first — matches the scoring engine's sort order).
     *
     * <p>Spring Data traverses the {@code @ManyToOne} via {@code submission.id}.
     */
    List<PerilExposure> findBySubmission_IdOrderByScoreDesc(UUID submissionId);

    /**
     * Returns all peril exposure rows for the given submission.
     *
     * <p>Spring Data traverses the {@code @ManyToOne} via {@code submission.id}.
     */
    List<PerilExposure> findBySubmission_Id(UUID submissionId);

    /**
     * Convenience alias for {@link #findBySubmission_Id(UUID)}.
     * Provided for callers that use the flat {@code submissionId} naming convention.
     */
    @Query("SELECT p FROM PerilExposure p WHERE p.submission.id = :submissionId")
    List<PerilExposure> findBySubmissionId(@Param("submissionId") UUID submissionId);
}
