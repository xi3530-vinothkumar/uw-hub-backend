package com.uw.copilot.submission;

import java.util.UUID;

/**
 * Thrown when a submission cannot be found by id.
 * Mapped to HTTP 404 by the global exception handler.
 */
public class SubmissionNotFoundException extends RuntimeException {

    public SubmissionNotFoundException(UUID id) {
        super("Submission not found: " + id);
    }
}
