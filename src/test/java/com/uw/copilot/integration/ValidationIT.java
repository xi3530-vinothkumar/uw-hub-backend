package com.uw.copilot.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.uw.copilot.api.ApprovalService;
import com.uw.copilot.api.ExportService;
import com.uw.copilot.api.ProfileOverrideService;
import com.uw.copilot.api.SubmissionController;
import com.uw.copilot.api.dto.CreateSubmissionRequest;
import com.uw.copilot.submission.SubmissionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * API-boundary validation (backend-java.md): {@code raw_text} must be non-blank
 * and no larger than 50 KB. Uses a web slice so no containers are required.
 */
@WebMvcTest(SubmissionController.class)
class ValidationIT {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;

    @MockBean SubmissionService submissionService;
    @MockBean ProfileOverrideService profileOverrideService;
    @MockBean ApprovalService approvalService;
    @MockBean ExportService exportService;
    @MockBean com.uw.copilot.submission.PhotoRepository photoRepository;

    @Test
    void rawTextOver50KB_returns400() throws Exception {
        String oversized = "x".repeat(51_201);
        mvc.perform(post("/api/v1/submissions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateSubmissionRequest(oversized))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void blankRawText_returns400() throws Exception {
        mvc.perform(post("/api/v1/submissions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rawText\":\"\"}"))
                .andExpect(status().isBadRequest());
    }
}
