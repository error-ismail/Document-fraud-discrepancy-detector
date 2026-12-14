package com.example.documentocr.client;

import java.util.List;
import java.util.Map;

public interface StructuredModel {
    StructuredResult askJson(String systemPrompt, String userPrompt, List<byte[]> images, Map<String, Object> schema);
}