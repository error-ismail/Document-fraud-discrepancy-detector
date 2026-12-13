package com.example.documentocr.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(@Valid @DefaultValue Pdf pdf, @Valid @DefaultValue Streaming streaming, @Valid @DefaultValue Model model) {
    public record Pdf(@DefaultValue("150") @Positive int dpi, @DefaultValue("1600") @Positive int maxImageSide, @DefaultValue("1000000") @Positive int maxPixels, @DefaultValue("10") @Positive int maxPages, @DefaultValue("true") boolean skipBlankPages, @DefaultValue("true") boolean cropMargins) {
    }
    public record Streaming(@DefaultValue("30") @Positive int timeoutMinutes) {
    }
    public record Model(@DefaultValue("600") @Positive int firstTokenTimeoutSeconds, @DefaultValue("60") @Positive int idleTimeoutSeconds, @DefaultValue("") String systemPrompt, @DefaultValue("true") boolean loopGuard, @DefaultValue("3") @Positive int maxConsecutiveFailures) {
    }
}