package com.uw.copilot.api;

import com.uw.copilot.api.dto.*;
import com.uw.copilot.common.EventLog;
import com.uw.copilot.submission.Photo;
import com.uw.copilot.submission.PhotoRepository;
import com.uw.copilot.submission.Submission;
import com.uw.copilot.submission.SubmissionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * G1 — Submission REST controller.
 *
 * All endpoints that trigger AI work return 202 Accepted; the frontend
 * polls GET /submissions/{id} until a terminal state (HLD §7).
 *
 * Error mapping is handled by {@link GlobalExceptionHandler}:
 *   SubmissionNotFoundException → 404
 *   IllegalStateException       → 409 (invalid state transitions, not-approved exports)
 *   IllegalArgumentException    → 400
 *   Bean-validation failures    → 400
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/submissions")
@Validated
@RequiredArgsConstructor
public class SubmissionController {

    // ── Photo upload constraints ───────────────────────────────────────────────
    private static final int MAX_PHOTOS_PER_SUBMISSION = 8;
    private static final long MAX_PHOTO_BYTES          = 10L * 1024 * 1024; // 10 MB
    private static final Set<String> ALLOWED_PHOTO_TYPES = Set.of(
            "image/jpeg", "image/png");

    private final SubmissionService      submissionService;
    private final ProfileOverrideService profileOverrideService;
    private final ApprovalService        approvalService;
    private final ExportService          exportService;
    private final PhotoRepository        photoRepo;

    // ── GET / — list all submissions → 200 ───────────────────────────────────

    @GetMapping
    public List<com.uw.copilot.api.dto.SubmissionSummaryDTO> list() {
        return submissionService.listAll();
    }

    // ── POST / — create submission → 201 ─────────────────────────────────────

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SubmissionResponse create(@RequestBody @Valid CreateSubmissionRequest req) {
        return SubmissionResponse.from(submissionService.create(req.rawText()));
    }

    // ── POST / (multipart/form-data) — create submission with photos → 201 ───

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public SubmissionResponse createMultipart(
            @RequestPart("rawText") String rawText,
            @RequestPart(value = "photos", required = false) List<MultipartFile> photos) {

        if (rawText == null || rawText.isBlank()) {
            throw new IllegalArgumentException("rawText must not be blank");
        }
        if (rawText.length() > 51200) {
            throw new IllegalArgumentException("rawText exceeds maximum allowed length of 51200 characters");
        }

        // ── Photo validation (runs BEFORE creating the submission so that
        //    rejected requests leave no orphan rows in the database) ───────────
        if (photos != null) {
            long nonEmpty = photos.stream().filter(f -> f != null && !f.isEmpty()).count();
            if (nonEmpty > MAX_PHOTOS_PER_SUBMISSION) {
                throw new IllegalArgumentException(
                        "maximum " + MAX_PHOTOS_PER_SUBMISSION + " photos per submission");
            }
            for (MultipartFile f : photos) {
                if (f == null || f.isEmpty()) {
                    continue;
                }
                String ct = f.getContentType();
                if (ct == null || !ALLOWED_PHOTO_TYPES.contains(ct)) {
                    throw new IllegalArgumentException(
                            "unsupported photo content type '" + ct +
                            "'; allowed types are image/jpeg and image/png");
                }
                if (f.getSize() > MAX_PHOTO_BYTES) {
                    throw new IllegalArgumentException(
                            "photo '" + f.getOriginalFilename() +
                            "' exceeds the maximum allowed size of 10 MB");
                }
            }
        }

        Submission sub = submissionService.create(rawText.trim());

        if (photos != null) {
            for (MultipartFile f : photos) {
                if (f == null || f.isEmpty()) {
                    continue;
                }
                try {
                    String imageRef = "data:" + f.getContentType() + ";base64," +
                            Base64.getEncoder().encodeToString(f.getBytes());
                    photoRepo.save(Photo.builder()
                            .imageRef(imageRef)
                            .analysisStatus("PENDING")
                            .submission(sub)
                            .build());
                } catch (IOException e) {
                    log.warn("Failed to read bytes for uploaded photo '{}': {}", f.getOriginalFilename(), e.getMessage());
                }
            }
        }

        return SubmissionResponse.from(sub);
    }

    // ── POST /{id}/extract → 202 ─────────────────────────────────────────────

    @PostMapping("/{id}/extract")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void extract(@PathVariable UUID id) {
        submissionService.startExtraction(id);
    }

    // ── POST /{id}/evaluate → 202 ────────────────────────────────────────────

    @PostMapping("/{id}/evaluate")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void evaluate(@PathVariable UUID id) {
        submissionService.evaluateExpress(id);
    }

    // ── PATCH /{id}/profile → 200 ────────────────────────────────────────────

    @PatchMapping("/{id}/profile")
    @ResponseStatus(HttpStatus.OK)
    public void overrideProfile(
            @PathVariable UUID id,
            @RequestBody @Valid ProfileOverrideRequest req) {
        profileOverrideService.override(id, req.fieldName(), req.value());
    }

    // ── POST /{id}/enrich → 202 ──────────────────────────────────────────────

    @PostMapping("/{id}/enrich")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void enrich(@PathVariable UUID id) {
        submissionService.startEnrichment(id);
    }

    // ── POST /{id}/score → 202 ───────────────────────────────────────────────

    @PostMapping("/{id}/score")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void score(@PathVariable UUID id) {
        submissionService.startScoring(id);
    }

    // ── GET /{id} → 200 ──────────────────────────────────────────────────────

    @GetMapping("/{id}")
    public SubmissionResponse getDetails(@PathVariable UUID id) {
        return submissionService.getDetails(id);
    }

    // ── GET /{id}/events → 200 ───────────────────────────────────────────────

    @GetMapping("/{id}/events")
    public List<EventLogDTO> getEvents(@PathVariable UUID id) {
        List<EventLog> events = submissionService.getEvents(id);
        return events.stream()
                .map(EventLogDTO::from)
                .collect(Collectors.toList());
    }

    // ── POST /{id}/decision/approve → 200 ────────────────────────────────────

    @PostMapping("/{id}/decision/approve")
    @ResponseStatus(HttpStatus.OK)
    public void approve(
            @PathVariable UUID id,
            @RequestBody(required = false) ApproveRequest req) {
        String approver = (req != null) ? req.resolvedApprovedBy() : "underwriter";
        approvalService.approve(id, approver);
    }

    // ── POST /{id}/export → 200 or 409 ───────────────────────────────────────

    /**
     * Builds and returns the UW export summary as JSON.
     * Returns 409 if the current decision is not HUMAN_APPROVED (thrown by ExportService
     * as IllegalStateException and mapped by GlobalExceptionHandler).
     */
    @PostMapping("/{id}/export")
    public ResponseEntity<Map<String, Object>> export(@PathVariable UUID id) {
        Map<String, Object> payload = exportService.export(id);
        return ResponseEntity.ok(payload);
    }
}
