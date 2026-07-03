package com.uw.copilot.api.dto;

import com.uw.copilot.submission.Photo;
import com.uw.copilot.submission.PhotoFinding;

import java.util.List;
import java.util.UUID;

/**
 * Read-only projection of a photo and its findings, safe to serialize to JSON.
 */
public record PhotoResultDTO(
        UUID id,
        String filename,
        Integer conditionScore,
        List<String> findings,
        boolean failed,
        String thumbnailUrl
) {
    public static PhotoResultDTO from(Photo p, List<PhotoFinding> photoFindings) {
        String imageRef = p.getImageRef();
        String filename;
        if (imageRef == null || imageRef.isBlank()) {
            filename = "photo.jpg";
        } else {
            int lastSlash = imageRef.lastIndexOf('/');
            filename = lastSlash >= 0 && lastSlash < imageRef.length() - 1
                    ? imageRef.substring(lastSlash + 1)
                    : imageRef;
        }

        List<String> findings = photoFindings.stream()
                .map(f -> f.getLabel() + ": " + f.getDetail())
                .toList();

        boolean failed = "FAILED".equals(p.getAnalysisStatus());

        return new PhotoResultDTO(
                p.getId(),
                filename,
                p.getConditionScore(),
                findings,
                failed,
                null
        );
    }
}
