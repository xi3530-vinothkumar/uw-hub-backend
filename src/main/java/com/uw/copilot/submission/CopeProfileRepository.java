package com.uw.copilot.submission;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CopeProfileRepository extends JpaRepository<CopeProfile, UUID> {

    List<CopeProfile> findBySubmissionId(UUID submissionId);

    Optional<CopeProfile> findBySubmissionIdAndFieldName(UUID submissionId, String fieldName);
}
