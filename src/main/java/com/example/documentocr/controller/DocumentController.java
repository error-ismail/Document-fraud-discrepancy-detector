package com.example.documentocr.controller;

import com.example.documentocr.dto.AnalysisResponse;
import com.example.documentocr.exception.DocumentNotFoundException;
import com.example.documentocr.exception.DocumentNotReadyException;
import com.example.documentocr.store.DocumentStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/documents")
public class DocumentController {
    private final DocumentStore store;
    public DocumentController(DocumentStore store) {
        this.store = store;
    }
    @GetMapping("/{id}")
    public AnalysisResponse get(@PathVariable String id) {
        return store.load(id);
    }
    @GetMapping(value = "/{id}/text", produces = "text/plain;charset=UTF-8")
    public String text(@PathVariable String id) {
        return store.loadText(id);
    }
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        if (AnalysisResponse.PROCESSING.equals(store.load(id).status())) {
            throw new DocumentNotReadyException("Text extraction is still in progress");
        }
        if (!store.delete(id)) {
            throw new DocumentNotFoundException("Document not found or expired");
        }
        return ResponseEntity.noContent().build();
    }
}