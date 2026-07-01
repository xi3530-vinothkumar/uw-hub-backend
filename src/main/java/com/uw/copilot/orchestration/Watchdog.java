package com.uw.copilot.orchestration;

import com.uw.copilot.common.EventLogger;
import com.uw.copilot.submission.Submission;
import com.uw.copilot.submission.SubmissionRepository;
import com.uw.copilot.submission.SubmissionStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Activity-based watchdog (F3).
 *
 * <p>Every 5 minutes, scans for submissions that are not yet in a terminal state
 * and whose {@code last_activity_at} is more than 15 minutes in the past.
 * For each such submission, re-publishes the appropriate pending task so the
 * pipeline can make progress after a transient failure.
 *
 * <p>Idempotency: the republished tasks carry new taskIds so ResultListener's
 * task_results guard absorbs duplicates. An accidental double-fire is safe.
 *
 * <p>The 15-minute threshold exceeds the worst-case single-task retry envelope
 * (180s × 3 + TTL backoff ≈ 10–11 min) so an actively-retrying task never
 * trips the watchdog. See docs/HLD.md §16.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Watchdog {

    /** Statuses that indicate a terminal outcome — watchdog skips these. */
    private static final List<SubmissionStatus> TERMINAL_STATUSES = List.of(
            SubmissionStatus.DECIDED,
            SubmissionStatus.APPROVED,
            SubmissionStatus.FAILED_AI,
            SubmissionStatus.FAILED_ENRICHMENT,
            SubmissionStatus.FAILED_SCORING
    );

    /** Stale threshold: 15 minutes without activity. */
    private static final long STALE_MINUTES = 15L;

    private final SubmissionRepository    submissionRepo;
    private final OrchestrationService    orchestrationService;
    private final EventLogger             eventLogger;

    /**
     * Runs every 5 minutes. Finds stale non-terminal submissions and republishes
     * their pending tasks.
     */
    @Scheduled(fixedDelay = 300_000L)
    public void run() {
        OffsetDateTime staleThreshold = OffsetDateTime.now().minusMinutes(STALE_MINUTES);

        List<Submission> candidates = submissionRepo.findByStatusNotIn(TERMINAL_STATUSES);

        List<Submission> stale = candidates.stream()
                .filter(s -> s.getLastActivityAt() != null
                        && s.getLastActivityAt().isBefore(staleThreshold))
                .toList();

        if (stale.isEmpty()) {
            log.debug("Watchdog: no stale submissions found");
            return;
        }

        log.info("Watchdog: found {} stale submission(s)", stale.size());

        for (Submission sub : stale) {
            try {
                log.info("Watchdog: republishing for submissionId={} status={} lastActivity={}",
                        sub.getId(), sub.getStatus(), sub.getLastActivityAt());

                orchestrationService.republishPendingTask(sub);

                eventLogger.log(sub.getId(), null, EventLogger.WATCHDOG_REPUBLISHED,
                        "SUCCESS", "SYSTEM",
                        Map.of("status", sub.getStatus().name(),
                               "lastActivityAt", sub.getLastActivityAt().toString()));

            } catch (Exception e) {
                // Never let a single-submission failure abort the watchdog loop
                log.error("Watchdog: republish failed for submissionId={}: {}",
                        sub.getId(), e.getMessage(), e);
                eventLogger.log(sub.getId(), null, EventLogger.WATCHDOG_REPUBLISHED,
                        "FAILURE", "SYSTEM",
                        Map.of("error", e.getMessage()));
            }
        }
    }
}
