package com.uw.copilot.api.dto;

/**
 * Optional request body for POST /api/v1/submissions/{id}/decision/approve.
 * approvedBy defaults to "underwriter" if not supplied.
 */
public record ApproveRequest(String approvedBy) {

    public String resolvedApprovedBy() {
        return (approvedBy != null && !approvedBy.isBlank()) ? approvedBy : "underwriter";
    }
}
