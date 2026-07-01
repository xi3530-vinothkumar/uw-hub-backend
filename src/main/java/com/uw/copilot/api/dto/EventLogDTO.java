package com.uw.copilot.api.dto;

import com.uw.copilot.common.EventLog;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Read-only projection of an event_logs row.
 */
public record EventLogDTO(
        UUID id,
        UUID taskId,
        String eventType,
        String status,
        String actor,
        String detail,
        String errorMessage,
        OffsetDateTime createdAt
) {
    public static EventLogDTO from(EventLog el) {
        return new EventLogDTO(
                el.getId(),
                el.getTaskId(),
                el.getEventType(),
                el.getStatus(),
                el.getActor(),
                el.getDetail(),
                el.getErrorMessage(),
                el.getCreatedAt()
        );
    }
}
