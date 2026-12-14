package com.example.documentocr.service.invoice;

import java.util.List;
import java.util.Map;

public record PageData(int page, Map<String, String> header, List<Map<String, String>> items, List<String> notes, boolean failed) {
    public boolean hasData() {
        return !failed && (!items.isEmpty() || header.values().stream().anyMatch(v -> v != null && !v.isBlank()));
    }
    public static PageData failed(int page, String reason) {
        return new PageData(page, Map.of(), List.of(), List.of("page %d could not be processed (%s); its content is missing from the result".formatted(page, reason)), true);
    }
    public static PageData empty(int page, List<String> notes) {
        return new PageData(page, Map.of(), List.of(), List.copyOf(notes), false);
    }
}