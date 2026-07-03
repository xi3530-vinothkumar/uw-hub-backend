package com.uw.copilot.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.uw.copilot.api.dto.*;
import com.uw.copilot.common.EventLog;
import com.uw.copilot.submission.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * G1 — SubmissionController slice tests.
 *
 * Uses @WebMvcTest to load only the web layer (controller + exception handler).
 * All services are replaced by Mockito mocks.
 */
@WebMvcTest(SubmissionController.class)
class SubmissionControllerTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;

    @MockBean SubmissionService       submissionService;
    @MockBean ProfileOverrideService  profileOverrideService;
    @MockBean ApprovalService         approvalService;
    @MockBean ExportService           exportService;
    @MockBean com.uw.copilot.submission.PhotoRepository photoRepository;

    // ── helpers ──────────────────────────────────────────────────────────────

    private UUID randomId() { return UUID.randomUUID(); }

    private Submission draftSubmission(UUID id, String rawText) {
        Submission s = new Submission();
        s.setId(id);
        s.setRawText(rawText);
        s.setStatus(SubmissionStatus.DRAFT);
        s.setExpressPath(false);
        OffsetDateTime now = OffsetDateTime.now();
        s.setCreatedAt(now);
        s.setUpdatedAt(now);
        s.setLastActivityAt(now);
        return s;
    }

    private SubmissionResponse draftResponse(UUID id, String rawText) {
        return SubmissionResponse.from(draftSubmission(id, rawText));
    }

    // ── POST / ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("POST / returns 201 with submission id and DRAFT status")
    void createSubmission_returns201() throws Exception {
        UUID id = randomId();
        String rawText = "Test property at 123 Main St";
        given(submissionService.create(rawText)).willReturn(draftSubmission(id, rawText));

        mvc.perform(post("/api/v1/submissions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateSubmissionRequest(rawText))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    @DisplayName("POST / returns 400 when rawText is blank")
    void createSubmission_blankText_returns400() throws Exception {
        mvc.perform(post("/api/v1/submissions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rawText\":\"\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST / returns 400 when rawText exceeds 50 KB")
    void createSubmission_tooLargeText_returns400() throws Exception {
        String oversized = "x".repeat(51_201);
        mvc.perform(post("/api/v1/submissions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateSubmissionRequest(oversized))))
                .andExpect(status().isBadRequest());
    }

    // ── POST /{id}/extract ────────────────────────────────────────────────────

    @Test
    @DisplayName("POST /{id}/extract returns 202 Accepted")
    void extract_returns202() throws Exception {
        UUID id = randomId();
        willDoNothing().given(submissionService).startExtraction(id);

        mvc.perform(post("/api/v1/submissions/{id}/extract", id))
                .andExpect(status().isAccepted());
    }

    @Test
    @DisplayName("POST /{id}/extract returns 404 when submission not found")
    void extract_notFound_returns404() throws Exception {
        UUID id = randomId();
        willThrow(new SubmissionNotFoundException(id))
                .given(submissionService).startExtraction(id);

        mvc.perform(post("/api/v1/submissions/{id}/extract", id))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("POST /{id}/extract returns 409 when not in DRAFT")
    void extract_wrongState_returns409() throws Exception {
        UUID id = randomId();
        willThrow(new IllegalStateException("Submission is not in DRAFT"))
                .given(submissionService).startExtraction(id);

        mvc.perform(post("/api/v1/submissions/{id}/extract", id))
                .andExpect(status().isConflict());
    }

    // ── POST /{id}/evaluate ───────────────────────────────────────────────────

    @Test
    @DisplayName("POST /{id}/evaluate returns 202 Accepted")
    void evaluate_returns202() throws Exception {
        UUID id = randomId();
        willDoNothing().given(submissionService).evaluateExpress(id);

        mvc.perform(post("/api/v1/submissions/{id}/evaluate", id))
                .andExpect(status().isAccepted());
    }

    @Test
    @DisplayName("POST /{id}/evaluate returns 404 when submission not found")
    void evaluate_notFound_returns404() throws Exception {
        UUID id = randomId();
        willThrow(new SubmissionNotFoundException(id))
                .given(submissionService).evaluateExpress(id);

        mvc.perform(post("/api/v1/submissions/{id}/evaluate", id))
                .andExpect(status().isNotFound());
    }

    // ── PATCH /{id}/profile ──────────────────────────────────────────────────

    @Test
    @DisplayName("PATCH /{id}/profile returns 200 OK")
    void overrideProfile_returns200() throws Exception {
        UUID id = randomId();
        willDoNothing().given(profileOverrideService).override(id, "construction_type", "Masonry");

        mvc.perform(patch("/api/v1/submissions/{id}/profile", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fieldName\":\"construction_type\",\"value\":\"Masonry\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("PATCH /{id}/profile returns 400 when fieldName is blank")
    void overrideProfile_blankField_returns400() throws Exception {
        UUID id = randomId();

        mvc.perform(patch("/api/v1/submissions/{id}/profile", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fieldName\":\"\",\"value\":\"Masonry\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("PATCH /{id}/profile returns 400 when field not found")
    void overrideProfile_fieldNotFound_returns400() throws Exception {
        UUID id = randomId();
        willThrow(new IllegalArgumentException("No COPE field 'unknown_field' found"))
                .given(profileOverrideService).override(id, "unknown_field", "value");

        mvc.perform(patch("/api/v1/submissions/{id}/profile", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fieldName\":\"unknown_field\",\"value\":\"value\"}"))
                .andExpect(status().isBadRequest());
    }

    // ── POST /{id}/enrich ────────────────────────────────────────────────────

    @Test
    @DisplayName("POST /{id}/enrich returns 202 Accepted")
    void enrich_returns202() throws Exception {
        UUID id = randomId();
        willDoNothing().given(submissionService).startEnrichment(id);

        mvc.perform(post("/api/v1/submissions/{id}/enrich", id))
                .andExpect(status().isAccepted());
    }

    // ── POST /{id}/score ─────────────────────────────────────────────────────

    @Test
    @DisplayName("POST /{id}/score returns 202 Accepted")
    void score_returns202() throws Exception {
        UUID id = randomId();
        willDoNothing().given(submissionService).startScoring(id);

        mvc.perform(post("/api/v1/submissions/{id}/score", id))
                .andExpect(status().isAccepted());
    }

    // ── GET /{id} ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("GET /{id} returns 200 with submission details")
    void getDetails_returns200() throws Exception {
        UUID id = randomId();
        SubmissionResponse response = draftResponse(id, "Sample text");
        given(submissionService.getDetails(id)).willReturn(response);

        mvc.perform(get("/api/v1/submissions/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    @DisplayName("GET /{id} returns 404 when submission not found")
    void getDetails_notFound_returns404() throws Exception {
        UUID id = randomId();
        given(submissionService.getDetails(id))
                .willThrow(new SubmissionNotFoundException(id));

        mvc.perform(get("/api/v1/submissions/{id}", id))
                .andExpect(status().isNotFound());
    }

    // ── GET /{id}/events ─────────────────────────────────────────────────────

    @Test
    @DisplayName("GET /{id}/events returns 200 with event list")
    void getEvents_returns200() throws Exception {
        UUID id = randomId();
        given(submissionService.getEvents(id)).willReturn(List.of());

        mvc.perform(get("/api/v1/submissions/{id}/events", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
    }

    @Test
    @DisplayName("GET /{id}/events returns 404 when submission not found")
    void getEvents_notFound_returns404() throws Exception {
        UUID id = randomId();
        given(submissionService.getEvents(id))
                .willThrow(new SubmissionNotFoundException(id));

        mvc.perform(get("/api/v1/submissions/{id}/events", id))
                .andExpect(status().isNotFound());
    }

    // ── POST /{id}/decision/approve ───────────────────────────────────────────

    @Test
    @DisplayName("POST /{id}/decision/approve returns 200 OK")
    void approve_returns200() throws Exception {
        UUID id = randomId();
        willDoNothing().given(approvalService).approve(eq(id), anyString());

        mvc.perform(post("/api/v1/submissions/{id}/decision/approve", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvedBy\":\"uw_demo\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("POST /{id}/decision/approve with no body uses default approver")
    void approve_noBody_uses_default_approver() throws Exception {
        UUID id = randomId();
        willDoNothing().given(approvalService).approve(eq(id), eq("underwriter"));

        mvc.perform(post("/api/v1/submissions/{id}/decision/approve", id))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("POST /{id}/decision/approve returns 409 when no decision exists")
    void approve_noDecision_returns409() throws Exception {
        UUID id = randomId();
        willThrow(new IllegalStateException("No current decision exists"))
                .given(approvalService).approve(eq(id), anyString());

        mvc.perform(post("/api/v1/submissions/{id}/decision/approve", id))
                .andExpect(status().isConflict());
    }

    // ── POST /{id}/export ─────────────────────────────────────────────────────

    @Test
    @DisplayName("POST /{id}/export returns 200 with export payload")
    void export_returns200() throws Exception {
        UUID id = randomId();
        Map<String, Object> payload = Map.of("submissionId", id.toString());
        given(exportService.export(id)).willReturn(payload);

        mvc.perform(post("/api/v1/submissions/{id}/export", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.submissionId").value(id.toString()));
    }

    @Test
    @DisplayName("POST /{id}/export returns 409 when decision not approved")
    void export_notApproved_returns409() throws Exception {
        UUID id = randomId();
        given(exportService.export(id))
                .willThrow(new IllegalStateException(
                        "NOT_APPROVED: current decision is AI_PROPOSED"));

        mvc.perform(post("/api/v1/submissions/{id}/export", id))
                .andExpect(status().isConflict());
    }

    // ── POST / (multipart) — photo validation ────────────────────────────────

    @Test
    @DisplayName("POST / multipart with 9 photos returns 400")
    void createMultipart_ninePhotos_returns400() throws Exception {
        MockMultipartFile rawText = new MockMultipartFile(
                "rawText", "", "text/plain", "Some property text".getBytes());
        byte[] jpegBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, 0x01};

        MockMultipartHttpServletRequestBuilder req =
                (MockMultipartHttpServletRequestBuilder) multipart("/api/v1/submissions").file(rawText);
        for (int i = 0; i < 9; i++) {
            req.file(new MockMultipartFile(
                    "photos", "photo" + i + ".jpg", "image/jpeg", jpegBytes));
        }

        mvc.perform(req)
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST / multipart with image/gif returns 400 with content-type in message")
    void createMultipart_gifContentType_returns400() throws Exception {
        MockMultipartFile rawText = new MockMultipartFile(
                "rawText", "", "text/plain", "Some property text".getBytes());
        MockMultipartFile gif = new MockMultipartFile(
                "photos", "animation.gif", "image/gif",
                new byte[]{0x47, 0x49, 0x46, 0x38});

        mvc.perform(multipart("/api/v1/submissions")
                        .file(rawText)
                        .file(gif))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("image/gif")));
    }

    @Test
    @DisplayName("POST / multipart with file > 10 MB returns 400")
    void createMultipart_overSizeFile_returns400() throws Exception {
        MockMultipartFile rawText = new MockMultipartFile(
                "rawText", "", "text/plain", "Some property text".getBytes());
        // 10 MB + 1 byte exceeds the 10 MB per-file limit
        byte[] oversize = new byte[10 * 1024 * 1024 + 1];
        Arrays.fill(oversize, (byte) 0x00);
        MockMultipartFile bigPhoto = new MockMultipartFile(
                "photos", "big.png", "image/png", oversize);

        mvc.perform(multipart("/api/v1/submissions")
                        .file(rawText)
                        .file(bigPhoto))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST / multipart valid PNG → 201 and imageRef starts with data:image/png;base64,")
    void createMultipart_validPng_returns201_withCorrectImageRef() throws Exception {
        UUID id = randomId();
        Submission sub = draftSubmission(id, "Some property text");
        given(submissionService.create("Some property text")).willReturn(sub);
        given(photoRepository.save(any(Photo.class))).willAnswer(inv -> inv.getArgument(0));

        MockMultipartFile rawText = new MockMultipartFile(
                "rawText", "", "text/plain", "Some property text".getBytes());
        // Minimal valid 1×1 PNG bytes
        byte[] pngBytes = new byte[]{
            (byte)0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
        };
        MockMultipartFile png = new MockMultipartFile(
                "photos", "roof.png", "image/png", pngBytes);

        mvc.perform(multipart("/api/v1/submissions")
                        .file(rawText)
                        .file(png))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id.toString()));

        ArgumentCaptor<Photo> captor = ArgumentCaptor.forClass(Photo.class);
        then(photoRepository).should().save(captor.capture());
        assertThat(captor.getValue().getImageRef())
                .startsWith("data:image/png;base64,");
    }

    @Test
    @DisplayName("POST / multipart with exactly 8 photos → 201")
    void createMultipart_eightPhotos_returns201() throws Exception {
        UUID id = randomId();
        Submission sub = draftSubmission(id, "Some property text");
        given(submissionService.create("Some property text")).willReturn(sub);
        given(photoRepository.save(any(Photo.class))).willAnswer(inv -> inv.getArgument(0));

        MockMultipartFile rawText = new MockMultipartFile(
                "rawText", "", "text/plain", "Some property text".getBytes());
        byte[] jpegBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

        MockMultipartHttpServletRequestBuilder req =
                (MockMultipartHttpServletRequestBuilder) multipart("/api/v1/submissions").file(rawText);
        for (int i = 0; i < 8; i++) {
            req.file(new MockMultipartFile(
                    "photos", "photo" + i + ".jpg", "image/jpeg", jpegBytes));
        }

        mvc.perform(req)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id.toString()));

        then(photoRepository).should(times(8)).save(any(Photo.class));
    }
}
