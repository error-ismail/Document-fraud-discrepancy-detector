package com.example.documentocr.dto;

import java.util.List;

public record AnalysisResponse(int pageCount, List<PageResult> pages) {
}