package com.example.documentocr.dto;

import java.time.Instant;
import java.util.List;

public record AnalysisResponse(String documentId, String status, int pageCount, Instant createdAt, Instant expiresAt, List<PageResult> pages) {
    public static final String PROCESSING = "PROCESSING";
    public static final String COMPLETED = "COMPLETED";
    public static final String PARTIAL = "PARTIAL";
    public static final String FAILED = "FAILED";
    public static final String CANCELLED = "CANCELLED";
}