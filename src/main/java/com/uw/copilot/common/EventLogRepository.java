package com.uw.copilot.common;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface EventLogRepository extends JpaRepository<EventLog, UUID> {

    List<EventLog> findBySubmissionIdOrderByCreatedAtAsc(UUID submissionId);
}
