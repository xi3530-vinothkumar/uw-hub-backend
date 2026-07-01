package com.uw.copilot.api;

import com.uw.copilot.api.dto.*;
import com.uw.copilot.common.EventLog;
import com.uw.copilot.submission.SubmissionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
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
@RestController
@RequestMapping("/api/v1/submissions")
@Validated
@RequiredArgsConstructor
public class SubmissionController {

    private final SubmissionService    submissionService;
    private final ProfileOverrideService profileOverrideService;
    private final ApprovalService      approvalService;
    private final ExportService        exportService;

    // ── POST / — create submission → 201 ─────────────────────────────────────

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SubmissionResponse create(@RequestBody @Valid CreateSubmissionRequest req) {
        return SubmissionResponse.from(submissionService.create(req.rawText()));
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
