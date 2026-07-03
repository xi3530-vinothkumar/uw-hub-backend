package com.uw.copilot.enrichment;

import com.uw.copilot.submission.Submission;
import com.uw.copilot.submission.SubmissionRepository;
import com.uw.copilot.submission.SubmissionStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Orchestrates the full enrichment pipeline for a submission.
 *
 * <p>Flow:
 * <ol>
 *   <li>Geocode the address via {@link NominatimGeocoder} (may return empty on failure).</li>
 *   <li>Invoke every registered {@link PerilSource} adapter; each runs its own circuit
 *       breaker. On any per-adapter exception the adapter's fallback returns an
 *       "unavailable" row, so partial results are always saved.</li>
 *   <li>Persist all {@link PerilExposure} rows and advance the submission to
 *       {@code ENRICHED}.</li>
 * </ol>
 *
 * <p>All work is dispatched to the {@code enrichmentExecutor} bean (a fixed thread pool of
 * 3) so the RabbitMQ result-consumer thread is never blocked by HTTP calls.
 *
 * <p>See docs/LLD.md §7, docs/HLD.md §9 (state-machine row "→enrich").
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EnrichmentService {

    private final List<PerilSource> perilSources;
    private final NominatimGeocoder geocoder;
    private final PerilExposureRepository perilExposureRepository;
    private final SubmissionRepository submissionRepository;
    private final Executor enrichmentExecutor;
    // Self-reference through the Spring proxy so doEnrich() runs with a real transaction
    // (a plain this.doEnrich() call would bypass @Transactional).
    private final ObjectProvider<EnrichmentService> self;

    /** Statuses from which an enrichment run may legitimately start. */
    private static final java.util.Set<SubmissionStatus> ENRICHABLE_STATUSES =
            java.util.Set.of(SubmissionStatus.REVIEWED, SubmissionStatus.PROCESSING);

    /**
     * Runs the full enrichment pipeline asynchronously on the {@code enrichmentExecutor}.
     *
     * <p>The returned {@link CompletableFuture} completes when all adapters have been
     * called and all rows persisted. The orchestration service should listen on the future
     * (or let the state machine transition happen within {@link #doEnrich}).
     *
     * @param submissionId the submission to enrich
     * @param address      free-text property address (from COPE profile)
     * @param occupancy    occupancy description (from COPE profile)
     * @return a future resolving to {@code true} when enrichment was performed, or
     *         {@code false} when it was skipped (already enriched / concurrent run won);
     *         completes exceptionally on a fatal persistence error
     */
    public CompletableFuture<Boolean> enrich(UUID submissionId, String address, String occupancy) {
        return CompletableFuture.supplyAsync(
                () -> self.getObject().doEnrich(submissionId, address, occupancy),
                enrichmentExecutor);
    }

    // -------------------------------------------------------------------------
    // Core logic (runs on enrichmentExecutor thread)
    // -------------------------------------------------------------------------

    @Transactional
    public boolean doEnrich(UUID submissionId, String address, String occupancy) {
        // Claim the submission row (SELECT … FOR UPDATE). A concurrent enrichment run
        // blocks here until the first one commits ENRICHED, then sees the status and
        // skips — preventing duplicate exposure rows and duplicate re-scoring.
        Submission submission = submissionRepository.findWithLockById(submissionId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Submission not found for enrichment: " + submissionId));

        if (!ENRICHABLE_STATUSES.contains(submission.getStatus())) {
            log.info("Enrichment skipped for submission {} — status {} is not enrichable",
                    submissionId, submission.getStatus());
            return false;
        }

        log.info("Starting enrichment for submission {} address='{}'", submissionId, address);

        // Replace any rows from a previous (crashed/stale) run so a watchdog
        // republish never duplicates exposures.
        perilExposureRepository.deleteBySubmissionId(submissionId);

        // 1. Geocode — may return empty; adapters must tolerate null GeoPoint
        Optional<GeoPoint> maybePoint = Optional.empty();
        try {
            maybePoint = geocoder.geocode(address);
        } catch (Exception e) {
            // Circuit breaker fallback should handle this, but catch defensively
            log.warn("Geocoding threw unexpectedly for submission {} — proceeding without coordinates. {}",
                    submissionId, e.getMessage());
        }
        GeoPoint point = maybePoint.orElse(null);

        if (point != null) {
            log.debug("Geocoded address '{}' → ({}, {}) for submission {}", address,
                    point.lat(), point.lon(), submissionId);
        } else {
            log.warn("Geocoding returned no result for '{}' — adapters will use keyword fallback",
                    address);
        }

        // 2. Invoke all peril sources; accumulate results tolerating per-source failures
        List<PerilExposure> exposures = new ArrayList<>();
        for (PerilSource source : perilSources) {
            try {
                List<PerilExposure> rows = source.lookup(address, point, occupancy);
                if (rows != null) {
                    // Wire each exposure row to the submission entity
                    rows.forEach(row -> row.setSubmission(submission));
                    exposures.addAll(rows);
                    log.debug("Source '{}' returned {} row(s) for submission {}",
                            source.sourceName(), rows.size(), submissionId);
                }
            } catch (Exception e) {
                // Circuit breaker fallback should prevent reaching here, but be defensive
                log.error("Peril source '{}' threw unexpectedly for submission {} — recording unavailable. {}",
                        source.sourceName(), submissionId, e.getMessage());
                PerilExposure fallback = PerilExposure.builder()
                        .submission(submission)
                        .peril(source.sourceName())
                        .severity("unknown")
                        .score(0)
                        .rationale("Source " + source.sourceName() + " threw: " + e.getMessage())
                        .source("unavailable")
                        .build();
                exposures.add(fallback);
            }
        }

        // 3. Persist all rows
        perilExposureRepository.saveAll(exposures);
        log.info("Enrichment complete for submission {} — saved {} exposure row(s)", submissionId,
                exposures.size());

        // 4. Advance submission to ENRICHED
        submission.setStatus(SubmissionStatus.ENRICHED);
        submissionRepository.save(submission);
        log.info("Submission {} advanced to ENRICHED", submissionId);
        return true;
    }
}
