package com.uw.copilot.submission;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DecisionRepository extends JpaRepository<Decision, UUID> {

    Optional<Decision> findBySubmissionIdAndIsCurrentTrue(UUID submissionId);

    List<Decision> findBySubmissionIdOrderByVersionAsc(UUID submissionId);
}
