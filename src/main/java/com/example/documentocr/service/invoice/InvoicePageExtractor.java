package com.example.documentocr.service.invoice;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.example.documentocr.client.StructuredModel;
import com.example.documentocr.client.StructuredResult;
import com.example.documentocr.exception.ModelResponseException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

@Component
public class InvoicePageExtractor {
    private static final int MAX_PAGE_CHARS = 9_000;
    private final StructuredModel model;
    private final ObjectMapper mapper;
    private final String schemaJson;
    public InvoicePageExtractor(StructuredModel model, ObjectMapper mapper) {
        this.model = model;
        this.mapper = mapper;
        try {
            this.schemaJson = mapper.writeValueAsString(InvoiceSchema.schema());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invoice schema could not be serialised", e);
        }
    }
    public PageData extract(int page, String pageText, List<String> inheritedNotes) {
        List<String> notes = new ArrayList<>(inheritedNotes);
        String text = pageText == null ? "" : pageText;
        if (text.length() > MAX_PAGE_CHARS) {
            text = text.substring(0, MAX_PAGE_CHARS);
            notes.add("page %d: text is longer than %d characters, the rest was not analysed".formatted(page, MAX_PAGE_CHARS));
        }
        StructuredResult result = model.askJson("", "JSON schema of the answer:\n" + schemaJson + "\n\nPage text:\n" + text, List.of(), InvoiceSchema.schema());
        String json = stripFences(result.text());
        JsonNode root = tryParse(json);
        boolean recovered = false;
        if (root == null) {
            String repaired = JsonRepair.closeAfterLastCompleteItem(json);
            root = repaired == null ? null : tryParse(repaired);
            recovered = root != null;
        }
        if (root == null || !root.isObject()) {
            throw new ModelResponseException("Model did not return valid JSON for page " + page);
        }
        Map<String, String> header = new LinkedHashMap<>();
        for (String f : InvoiceSchema.HEADER_FIELDS) {
            header.put(f, asText(root.get(f)));
        }
        List<Map<String, String>> items = new ArrayList<>();
        JsonNode arr = root.get("items");
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                if (!n.isObject()) {
                    continue;
                }
                Map<String, String> item = new LinkedHashMap<>();
                for (String f : InvoiceSchema.ITEM_FIELDS) {
                    item.put(f, asText(n.get(f)));
                }
                items.add(item);
            }
        }
        if (recovered || result.truncated()) {
            notes.add("page %d: model output hit the length limit; %d product rows were recovered, later rows may be missing".formatted(page, items.size()));
        }
        return new PageData(page, header, items, notes, false);
    }
    private JsonNode tryParse(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return mapper.readTree(s);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
    private static String stripFences(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.strip();
        if (s.startsWith("```")) {
            s = s.replaceFirst("^```[a-zA-Z]*", "").replaceFirst("```\\s*$", "").strip();
        }
        return s;
    }
    private static String asText(JsonNode n) {
        if (n == null || n.isNull()) {
            return "";
        }
        return n.isValueNode() ? n.asText().strip() : n.toString();
    }
}