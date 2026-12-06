package com.drivescope.domain;

import com.drivescope.service.InputValidationException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

public record CaptureMetadata(Instant capturedAt, String sourceId) {
    public CaptureMetadata {
        if (capturedAt == null) throw new InputValidationException("MISSING_CAPTURE_TIME", "Capture time (capturedAt) is required");
        if (sourceId == null || sourceId.isBlank()) throw new InputValidationException("MISSING_SOURCE_ID", "Capture source (sourceId) is required");
        sourceId = sourceId.strip();
        if (sourceId.length() > 255) throw new InputValidationException("INVALID_SOURCE_ID", "Capture source (sourceId) exceeds 255 characters");
    }

    public static CaptureMetadata parse(String capturedAt, String sourceId) {
        if (capturedAt == null || capturedAt.isBlank()) throw new InputValidationException("MISSING_CAPTURE_TIME", "Capture time (capturedAt) is required");
        try {
            return new CaptureMetadata(OffsetDateTime.parse(capturedAt.strip()).toInstant(), sourceId);
        } catch (DateTimeParseException e) {
            throw new InputValidationException("INVALID_CAPTURE_TIME", "Capture time (capturedAt) must be an ISO-8601 timestamp with a UTC offset");
        }
    }
}
