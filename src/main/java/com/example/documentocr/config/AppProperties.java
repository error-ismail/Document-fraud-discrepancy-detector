package com.example.documentocr.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(@Valid @DefaultValue Pdf pdf, @Valid @DefaultValue Streaming streaming, @Valid @DefaultValue Model model, @Valid @DefaultValue Execution execution, @Valid @DefaultValue Store store, @Valid @DefaultValue Extraction extraction) {
    public record Pdf(@DefaultValue("150") @Positive int dpi, @DefaultValue("1600") @Positive int maxImageSide, @DefaultValue("1000000") @Positive int maxPixels, @DefaultValue("true") boolean skipBlankPages, @DefaultValue("true") boolean cropMargins) {
    }
    public record Streaming(@DefaultValue("30") @Positive int timeoutMinutes, @DefaultValue("15") @Positive int keepAliveSeconds) {
    }
    public record Model(@DefaultValue("600") @Positive int firstTokenTimeoutSeconds, @DefaultValue("60") @Positive int idleTimeoutSeconds, @DefaultValue("") String systemPrompt, @DefaultValue("true") boolean loopGuard, @DefaultValue("3") @Positive int maxConsecutiveFailures, @DefaultValue("Transcribe all text in this image.") String userPrompt) {
    }
    public record Execution(@DefaultValue("1") @Positive int workers, @DefaultValue("4") @PositiveOrZero int queueCapacity) {
    }
    public record Extraction(@DefaultValue("") String model, @DefaultValue("4096") @Positive int maxOutputTokens, @DefaultValue("300") @Positive int timeoutSeconds) {
    }
    public record Store(@DefaultValue("") String dir, @DefaultValue("60") @Positive int ttlMinutes, @DefaultValue("5") @Positive int cleanupMinutes) {
    }
}