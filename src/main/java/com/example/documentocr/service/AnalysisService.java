package com.example.documentocr.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import com.example.documentocr.client.ModelResult;
import com.example.documentocr.client.VisionModel;
import com.example.documentocr.config.AppProperties;
import com.example.documentocr.exception.ApiException;
import com.example.documentocr.exception.ClientDisconnectedException;
import com.example.documentocr.exception.InvalidPdfException;
import com.example.documentocr.service.pdf.PdfRenderer;
import com.example.documentocr.service.pdf.RenderedPage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class AnalysisService {
    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);
    private static final byte[] PDF_MAGIC = "%PDF".getBytes(StandardCharsets.US_ASCII);
    private final PdfRenderer pdfRenderer;
    private final VisionModel modelClient;
    private final ExecutorService executor;
    private final int maxPages;
    private final long timeoutMillis;
    public AnalysisService(PdfRenderer pdfRenderer, VisionModel modelClient, @Qualifier("analysisExecutor") ExecutorService executor, AppProperties props) {
        this.pdfRenderer = pdfRenderer;
        this.modelClient = modelClient;
        this.executor = executor;
        this.maxPages = props.pdf().maxPages();
        this.timeoutMillis = Duration.ofMinutes(props.streaming().timeoutMinutes()).toMillis();
    }
    public SseEmitter analyze(byte[] pdf, String prompt) {
        requirePdf(pdf);
        int pageCount = pdfRenderer.pageCount(pdf);
        if (pageCount == 0) {
            throw new InvalidPdfException("PDF has no pages");
        }
        if (pageCount > maxPages) {
            throw new InvalidPdfException("PDF has %d pages; the maximum allowed is %d".formatted(pageCount, maxPages));
        }
        SseEmitter emitter = new SseEmitter(timeoutMillis);
        executor.execute(() -> run(emitter, pdf, prompt));
        return emitter;
    }
    private void run(SseEmitter emitter, byte[] pdf, String prompt) {
        MDC.put("requestId", UUID.randomUUID().toString().substring(0, 8));
        long startedAt = System.currentTimeMillis();
        try {
            List<RenderedPage> pages = pdfRenderer.render(pdf);
            log.info("Rendered {} page(s)", pages.size());
            for (RenderedPage page : pages) {
                if (page.blank()) {
                    log.info("Page {} is blank, skipped", page.number());
                    send(emitter, "page_skipped", Map.of("page", page.number(), "reason", "blank"));
                    continue;
                }
                send(emitter, "page_start", Map.of("page", page.number()));
                streamPage(emitter, page, prompt);
            }
            send(emitter, "done", Map.of());
            emitter.complete();
            log.info("Completed in {} s", (System.currentTimeMillis() - startedAt) / 1000);
        } catch (ClientDisconnectedException e) {
            log.info("Client disconnected, stopped processing");
        } catch (ApiException e) {
            log.warn("Request failed: {}", e.getMessage());
            finishWithError(emitter, e.getMessage());
        } catch (RuntimeException e) {
            log.error("Request failed unexpectedly", e);
            finishWithError(emitter, "Unexpected error");
        } finally {
            MDC.remove("requestId");
        }
    }
    private void streamPage(SseEmitter emitter, RenderedPage page, String prompt) {
        WordBuffer words = new WordBuffer(w -> send(emitter, "token", Map.of("text", w)));
        try {
            ModelResult result = modelClient.ask(prompt, List.of(page.png()), words::accept);
            words.flush();
            long tokensPerSecond = result.elapsedMs() > 0 ? result.outputTokens() * 1000L / result.elapsedMs() : 0;
            log.info("Page {} done: promptTokens={}, outputTokens={}, {} ms (~{} output tok/s overall), truncated={}, looped={}", page.number(), result.promptTokens(), result.outputTokens(), result.elapsedMs(), tokensPerSecond, result.truncated(), result.looped());
            send(emitter, "page_end", Map.of("page", page.number(), "truncated", result.truncated(), "looped", result.looped()));
        } catch (ClientDisconnectedException e) {
            throw e;
        } catch (ApiException e) {
            log.warn("Page {} failed: {}", page.number(), e.getMessage());
            words.flush();
            send(emitter, "page_error", Map.of("page", page.number(), "error", e.getMessage()));
        } catch (RuntimeException e) {
            log.error("Page {} failed unexpectedly", page.number(), e);
            words.flush();
            send(emitter, "page_error", Map.of("page", page.number(), "error", "Unexpected error while processing this page"));
        }
    }
    private void finishWithError(SseEmitter emitter, String message) {
        try {
            send(emitter, "error", Map.of("error", message));
            emitter.complete();
        } catch (ClientDisconnectedException ignored) {
        }
    }
    private static void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            throw new ClientDisconnectedException();
        }
    }
    private static void requirePdf(byte[] data) {
        if (data.length < PDF_MAGIC.length) {
            throw new InvalidPdfException("File is empty or not a PDF");
        }
        for (int i = 0; i < PDF_MAGIC.length; i++) {
            if (data[i] != PDF_MAGIC[i]) {
                throw new InvalidPdfException("File is not a PDF");
            }
        }
    }
}