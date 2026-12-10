package com.example.documentocr.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AnalysisRequest(
        @NotBlank(message = "prompt is required")
        @Size(max = 2000, message = "prompt must be at most 2000 characters")
        String prompt) {
}