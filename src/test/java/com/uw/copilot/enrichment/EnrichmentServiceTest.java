package com.uw.copilot.enrichment;

import com.uw.copilot.submission.Submission;
import com.uw.copilot.submission.SubmissionRepository;
import com.uw.copilot.submission.SubmissionStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link EnrichmentService}.
 *
 * <p>Pure Mockito test — no Spring context. Verifies that:
 * <ul>
 *   <li>All peril sources are invoked with the geocoded coordinates and address.</li>
 *   <li>Each exposure row is wired to the submission entity before save.</li>
 *   <li>The submission is advanced to ENRICHED after all rows are saved.</li>
 *   <li>A per-source exception is caught and replaced with an "unavailable" row.</li>
 *   <li>Null GeoPoint (geocoding failure) is passed through without crashing.</li>
 *   <li>A run against a non-enrichable status is skipped (returns false, writes nothing).</li>
 *   <li>Previous exposure rows are deleted before the new batch is saved.</li>
 * </ul>
 */
class EnrichmentServiceTest {

    private NominatimGeocoder geocoder;
    private PerilExposureRepository repo;
    private SubmissionRepository submissionRepo;
    private PerilSource source1;
    private PerilSource source2;

    // Synchronous executor so tests run on the calling thread (deterministic)
    private final Executor syncExecutor = Runnable::run;

    private EnrichmentService service;

    private Submission submission;
    private UUID submissionId;

    @BeforeEach
    void setUp() {
        geocoder       = mock(NominatimGeocoder.class);
        repo           = mock(PerilExposureRepository.class);
        submissionRepo = mock(SubmissionRepository.class);
        source1        = mock(PerilSource.class, "source1");
        source2        = mock(PerilSource.class, "source2");

        @SuppressWarnings("unchecked")
        ObjectProvider<EnrichmentService> self = mock(ObjectProvider.class);

        service = new EnrichmentService(
                List.of(source1, source2),
                geocoder,
                repo,
                submissionRepo,
                syncExecutor,
                self);

        // The self-provider resolves to the service under test (no Spring proxy here,
        // so @Transactional semantics are not exercised — only the logic).
        when(self.getObject()).thenReturn(service);

        submissionId = UUID.randomUUID();
        submission = Submission.builder()
                .id(submissionId)
                .rawText("dummy")
                .status(SubmissionStatus.REVIEWED)
                .build();

        when(submissionRepo.findWithLockById(submissionId)).thenReturn(Optional.of(submission));
        when(source1.sourceName()).thenReturn("source1");
        when(source2.sourceName()).thenReturn("source2");
        when(submissionRepo.save(any())).thenReturn(submission);
    }

    // -------------------------------------------------------------------------
    // Happy path
    // -------------------------------------------------------------------------

    @Test
    void enrich_allSourcesInvoked_rowsWiredAndSaved() {
        GeoPoint point = new GeoPoint(40.71, -74.00);
        when(geocoder.geocode(anyString())).thenReturn(Optional.of(point));

        PerilExposure exposure1 = PerilExposure.builder()
                .peril("flood").severity("moderate").score(65).source("FEMA NFHL").build();
        PerilExposure exposure2 = PerilExposure.builder()
                .peril("earthquake").severity("low").score(35).source("USGS ASCE7").build();

        when(source1.lookup(anyString(), eq(point), anyString()))
                .thenReturn(List.of(exposure1));
        when(source2.lookup(anyString(), eq(point), anyString()))
                .thenReturn(List.of(exposure2));

        CompletableFuture<Boolean> future = service.enrich(submissionId, "123 Main St, NY", "office");
        assertTrue(future.join());

        // Both sources invoked
        verify(source1).lookup(eq("123 Main St, NY"), eq(point), eq("office"));
        verify(source2).lookup(eq("123 Main St, NY"), eq(point), eq("office"));

        // Submission wired on each row
        assertEquals(submission, exposure1.getSubmission());
        assertEquals(submission, exposure2.getSubmission());

        // Both rows saved
        verify(repo).saveAll(argThat(rows -> {
            @SuppressWarnings("unchecked")
            List<PerilExposure> list = (List<PerilExposure>) rows;
            return list.size() == 2;
        }));

        // Status advanced to ENRICHED
        assertEquals(SubmissionStatus.ENRICHED, submission.getStatus());
        verify(submissionRepo).save(submission);
    }

    // -------------------------------------------------------------------------
    // Geocoding failure — null GeoPoint passed through
    // -------------------------------------------------------------------------

    @Test
    void enrich_geocodingFails_nullPointPassedToAdapters() {
        when(geocoder.geocode(anyString())).thenReturn(Optional.empty());

        PerilExposure exposure = PerilExposure.builder()
                .peril("flood").severity("unknown").score(0).source("unavailable").build();
        when(source1.lookup(anyString(), isNull(), anyString())).thenReturn(List.of(exposure));
        when(source2.lookup(anyString(), isNull(), anyString())).thenReturn(List.of(exposure));

        service.enrich(submissionId, "unknown address", "retail").join();

        verify(source1).lookup(anyString(), isNull(), anyString());
        verify(source2).lookup(anyString(), isNull(), anyString());
    }

    // -------------------------------------------------------------------------
    // Per-source exception → fallback "unavailable" row
    // -------------------------------------------------------------------------

    @Test
    void enrich_oneSourceThrows_otherSourceSavedAndStatusAdvanced() {
        GeoPoint point = new GeoPoint(34.05, -118.24);
        when(geocoder.geocode(anyString())).thenReturn(Optional.of(point));

        when(source1.lookup(anyString(), any(), anyString()))
                .thenThrow(new RuntimeException("API timeout"));

        PerilExposure goodExposure = PerilExposure.builder()
                .peril("earthquake").severity("low").score(35).source("USGS ASCE7").build();
        when(source2.lookup(anyString(), any(), anyString()))
                .thenReturn(List.of(goodExposure));

        service.enrich(submissionId, "100 Wilshire Blvd, Los Angeles, CA 90024", "office").join();

        // Both sources attempted
        verify(source1).lookup(anyString(), any(), anyString());
        verify(source2).lookup(anyString(), any(), anyString());

        // Two rows expected: 1 fallback from source1 + 1 good from source2
        verify(repo).saveAll(argThat(rows -> {
            @SuppressWarnings("unchecked")
            List<PerilExposure> list = (List<PerilExposure>) rows;
            return list.size() == 2
                    && list.stream().anyMatch(e -> "unavailable".equals(e.getSource()))
                    && list.stream().anyMatch(e -> "USGS ASCE7".equals(e.getSource()));
        }));

        assertEquals(SubmissionStatus.ENRICHED, submission.getStatus());
    }

    // -------------------------------------------------------------------------
    // Submission not found — propagates as IllegalArgumentException
    // -------------------------------------------------------------------------

    @Test
    void enrich_submissionNotFound_futureFails() {
        when(submissionRepo.findWithLockById(submissionId)).thenReturn(Optional.empty());

        CompletableFuture<Boolean> future = service.enrich(submissionId, "some address", "retail");

        assertThrows(Exception.class, future::join);
    }

    // -------------------------------------------------------------------------
    // Geocode exception caught defensively
    // -------------------------------------------------------------------------

    @Test
    void enrich_geocodeThrows_proceedsWithNullPoint() {
        when(geocoder.geocode(anyString())).thenThrow(new RuntimeException("geocode error"));

        PerilExposure e = PerilExposure.builder()
                .peril("flood").severity("unknown").score(0).source("unavailable").build();
        when(source1.lookup(anyString(), isNull(), anyString())).thenReturn(List.of(e));
        when(source2.lookup(anyString(), isNull(), anyString())).thenReturn(List.of(e));

        // Should complete without throwing
        assertDoesNotThrow(() -> service.enrich(submissionId, "some address", "office").join());

        verify(source1).lookup(anyString(), isNull(), anyString());
        assertEquals(SubmissionStatus.ENRICHED, submission.getStatus());
    }

    // -------------------------------------------------------------------------
    // Idempotency — duplicate trigger is skipped
    // -------------------------------------------------------------------------

    @Test
    void enrich_alreadyEnriched_skipsAndReturnsFalse() {
        submission.setStatus(SubmissionStatus.ENRICHED);

        assertFalse(service.enrich(submissionId, "123 Main St, NY", "office").join());

        // Nothing written, no sources called, status untouched
        verify(repo, never()).deleteBySubmissionId(any());
        verify(repo, never()).saveAll(any());
        verify(source1, never()).lookup(anyString(), any(), anyString());
        verify(submissionRepo, never()).save(any());
        assertEquals(SubmissionStatus.ENRICHED, submission.getStatus());
    }

    @Test
    void enrich_fromProcessingStatus_isAllowed() {
        // Post-vision join barrier triggers enrichment while status is PROCESSING
        submission.setStatus(SubmissionStatus.PROCESSING);
        when(geocoder.geocode(anyString())).thenReturn(Optional.empty());
        when(source1.lookup(anyString(), isNull(), anyString())).thenReturn(List.of());
        when(source2.lookup(anyString(), isNull(), anyString())).thenReturn(List.of());

        assertTrue(service.enrich(submissionId, "some address", "office").join());
        assertEquals(SubmissionStatus.ENRICHED, submission.getStatus());
    }

    // -------------------------------------------------------------------------
    // Re-run replaces previous rows (delete-before-insert)
    // -------------------------------------------------------------------------

    @Test
    void enrich_deletesPreviousRowsBeforeSaving() {
        when(geocoder.geocode(anyString())).thenReturn(Optional.empty());
        PerilExposure e = PerilExposure.builder()
                .peril("flood").severity("low").score(20).source("FEMA NFHL").build();
        when(source1.lookup(anyString(), isNull(), anyString())).thenReturn(List.of(e));
        when(source2.lookup(anyString(), isNull(), anyString())).thenReturn(List.of());

        service.enrich(submissionId, "123 Main St, NY", "office").join();

        InOrder inOrder = inOrder(repo);
        inOrder.verify(repo).deleteBySubmissionId(submissionId);
        inOrder.verify(repo).saveAll(any());
    }
}
