package com.uw.copilot.submission;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SubmissionRepository extends JpaRepository<Submission, UUID> {

    List<Submission> findByStatusNotIn(List<SubmissionStatus> statuses);

    Optional<Submission> findById(UUID id);
}
