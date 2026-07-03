package com.uw.copilot.integration;

import com.uw.copilot.submission.Submission;
import com.uw.copilot.submission.SubmissionRepository;
import com.uw.copilot.submission.SubmissionStatus;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Polls the submissions table until a submission reaches an expected status, bridging the
 * async gap between publishing a (mock) result and the orchestrator advancing its state
 * machine. Throws {@link AssertionError} on timeout so tests fail with a clear message.
 */
public final class StatusPoller {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(45);
    private static final long POLL_INTERVAL_MS = 300;

    private StatusPoller() {
    }

    /** Await a single expected status using the default 45s timeout. */
    public static void awaitStatus(SubmissionRepository repo, UUID id, SubmissionStatus expected) {
        awaitStatus(repo, id, Set.of(expected), DEFAULT_TIMEOUT);
    }

    /** Await any of the given statuses within the supplied timeout. */
    public static void awaitStatus(SubmissionRepository repo, UUID id,
                                   Set<SubmissionStatus> anyOf, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        SubmissionStatus last = null;

        while (System.nanoTime() < deadline) {
            Optional<Submission> found = repo.findById(id);
            if (found.isPresent()) {
                last = found.get().getStatus();
                if (anyOf.contains(last)) {
                    return;
                }
            }
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while awaiting status " + anyOf
                    + " for submission " + id, e);
            }
        }

        throw new AssertionError("Timed out after " + timeout + " awaiting status " + anyOf
            + " for submission " + id + "; last observed status was " + last);
    }
}
