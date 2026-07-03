package com.uw.copilot.submission;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SubmissionRepository extends JpaRepository<Submission, UUID> {

    List<Submission> findByStatusNotIn(List<SubmissionStatus> statuses);

    Optional<Submission> findById(UUID id);

    /**
     * Loads the submission with a row-level write lock ({@code SELECT … FOR UPDATE}).
     * Used by the enrichment claim so two concurrent enrichment runs serialize on the
     * row: the loser blocks until the winner commits, then re-reads the status and skips.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Submission s WHERE s.id = :id")
    Optional<Submission> findWithLockById(@Param("id") UUID id);
}
