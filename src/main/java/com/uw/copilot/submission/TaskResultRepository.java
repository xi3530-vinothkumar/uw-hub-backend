package com.uw.copilot.submission;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface TaskResultRepository extends JpaRepository<TaskResult, UUID> {

    boolean existsByTaskId(UUID taskId);
}
