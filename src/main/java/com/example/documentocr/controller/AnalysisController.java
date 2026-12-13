package com.example.documentocr.controller;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.example.documentocr.dto.AnalysisRequest;
import com.example.documentocr.exception.InvalidRequestException;
import com.example.documentocr.exception.StorageException;
import com.example.documentocr.service.AnalysisService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
@RestController
@RequestMapping("/api/analyze")
public class AnalysisController {
    private static final Logger log = LoggerFactory.getLogger(AnalysisController.class);
    private final AnalysisService service;
    public AnalysisController(AnalysisService service) {
        this.service = service;
    }
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<SseEmitter> analyze(@RequestParam("file") MultipartFile file, @Valid @ModelAttribute AnalysisRequest request) {
        SseEmitter emitter = service.analyze(saveToTempFile(file), request.prompt());
        return ResponseEntity.ok().header("Cache-Control", "no-cache").header("X-Accel-Buffering", "no").body(emitter);
    }
    private static Path saveToTempFile(MultipartFile file) {
        Path temp;
        try {
            temp = Files.createTempFile("upload-", ".pdf");
        } catch (IOException e) {
            throw new StorageException("Server could not store the uploaded file", e);
        }
        try {
            file.transferTo(temp);
            return temp;
        } catch (IOException | IllegalStateException e) {
            deleteQuietly(temp);
            throw new InvalidRequestException("Uploaded file could not be read");
        }
    }
    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("Could not delete temp file {}: {}", file, e.getMessage());
        }
    }
}