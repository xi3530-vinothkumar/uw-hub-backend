package com.uw.copilot.submission;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/**
 * Spring Data repository for {@link PhotoFinding} rows.
 *
 * <p>Findings belong to a {@link Photo}; the primary read path is by photo id,
 * used when assembling the photo results for the GET /submissions/{id} response.
 */
public interface PhotoFindingRepository extends JpaRepository<PhotoFinding, UUID> {

    /**
     * Returns all findings for the given photo.
     *
     * <p>Spring Data traverses the {@code @ManyToOne} via {@code photo.id}.
     */
    @Query("SELECT f FROM PhotoFinding f WHERE f.photo.id = :photoId")
    List<PhotoFinding> findByPhotoId(@Param("photoId") UUID photoId);
}
