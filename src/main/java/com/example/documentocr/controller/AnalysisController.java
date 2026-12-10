package com.example.documentocr.controller;

import java.io.IOException;

import com.example.documentocr.dto.AnalysisRequest;
import com.example.documentocr.exception.InvalidRequestException;
import com.example.documentocr.service.AnalysisService;
import jakarta.validation.Valid;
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
    private final AnalysisService service;
    public AnalysisController(AnalysisService service) {
        this.service = service;
    }
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<SseEmitter> analyze(@RequestParam("file") MultipartFile file, @Valid @ModelAttribute AnalysisRequest request) {
        SseEmitter emitter = service.analyze(readBytes(file), request.prompt());
        return ResponseEntity.ok().header("Cache-Control", "no-cache").header("X-Accel-Buffering", "no").body(emitter);
    }
    private static byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new InvalidRequestException("Uploaded file could not be read");
        }
    }
}