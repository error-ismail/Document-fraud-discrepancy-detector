package com.example.documentocr.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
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
import com.example.documentocr.exception.ModelUnavailableException;
import com.example.documentocr.exception.ProcessingAbortedException;
import com.example.documentocr.service.pdf.PdfRenderer;
import com.example.documentocr.service.pdf.PdfSession;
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
    private final int maxConsecutiveFailures;
    private final long timeoutMillis;
    public AnalysisService(PdfRenderer pdfRenderer, VisionModel modelClient, @Qualifier("analysisExecutor") ExecutorService executor, AppProperties props) {
        this.pdfRenderer = pdfRenderer;
        this.modelClient = modelClient;
        this.executor = executor;
        this.maxPages = props.pdf().maxPages();
        this.maxConsecutiveFailures = props.model().maxConsecutiveFailures();
        this.timeoutMillis = Duration.ofMinutes(props.streaming().timeoutMinutes()).toMillis();
    }
    public SseEmitter analyze(Path pdf, String prompt) {
        boolean handedOver = false;
        try {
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
            handedOver = true;
            return emitter;
        } finally {
            if (!handedOver) {
                deleteQuietly(pdf);
            }
        }
    }
    private void run(SseEmitter emitter, Path pdf, String prompt) {
        MDC.put("requestId", UUID.randomUUID().toString().substring(0, 8));
        long startedAt = System.nanoTime();
        Summary summary = new Summary();
        try (PdfSession session = pdfRenderer.open(pdf)) {
            summary.pages = session.pageCount();
            for (int index = 0; index < summary.pages; index++) {
                processPage(emitter, session, index, prompt, summary);
            }
            send(emitter, "done", summary.toMap(elapsedMs(startedAt)));
            emitter.complete();
            log.info("Completed in {} s: {}", elapsedMs(startedAt) / 1000, summary.toMap(elapsedMs(startedAt)));
        }
        catch (ClientDisconnectedException e) {
            log.info("Client disconnected, stopped processing");
        }
        catch (ApiException e) {
            log.warn("Request failed: {}", e.getMessage());
            finishWithError(emitter, e.getMessage(), summary, startedAt);
        }
        catch (RuntimeException e) {
            log.error("Request failed unexpectedly", e);
            finishWithError(emitter, "Unexpected error", summary, startedAt);
        }
        finally {
            deleteQuietly(pdf);
            MDC.remove("requestId");
        }
    }
    private void processPage(SseEmitter emitter, PdfSession session, int index, String prompt, Summary summary) {
        int number = index + 1;
        RenderedPage page = renderOrNull(emitter, session, index, summary);
        if (page == null) {
            return;
        }
        if (page.blank()) {
            log.info("Page {} is blank, skipped", number);
            summary.skipped++;
            send(emitter, "page_skipped", Map.of("page", number, "reason", "blank"));
            return;
        }
        send(emitter, "page_start", Map.of("page", number));
        streamPage(emitter, page, prompt, summary);
    }
    private RenderedPage renderOrNull(SseEmitter emitter, PdfSession session, int index, Summary summary) {
        int number = index + 1;
        try {
            return session.render(index);
        }
        catch (ApiException e) {
            log.warn("Page {} could not be rendered: {}", number, e.getMessage());
            summary.failed++;
            send(emitter, "page_error", Map.of("page", number, "error", e.getMessage()));
        }
        catch (RuntimeException e) {
            log.error("Page {} could not be rendered", number, e);
            summary.failed++;
            send(emitter, "page_error", Map.of("page", number, "error", "Page could not be rendered"));
        }
        return null;
    }
    private void streamPage(SseEmitter emitter, RenderedPage page, String prompt, Summary summary) {
        WordBuffer words = new WordBuffer(w -> send(emitter, "token", Map.of("text", w)));
        try {
            ModelResult result = modelClient.ask(prompt, List.of(page.png()), words::accept);
            words.flush();
            long tokensPerSecond = result.elapsedMs() > 0 ? result.outputTokens() * 1000L / result.elapsedMs() : 0;
            log.info("Page {} done: promptTokens={}, outputTokens={}, {} ms (~{} output tok/s overall), truncated={}, looped={}", page.number(), result.promptTokens(), result.outputTokens(), result.elapsedMs(), tokensPerSecond, result.truncated(), result.looped());
            summary.pageSucceeded(result);
            send(emitter, "page_end", Map.of("page", page.number(), "truncated", result.truncated(), "looped", result.looped()));
        }
        catch (ClientDisconnectedException e) {
            throw e;
        }
        catch (ModelUnavailableException e) {
            log.warn("Page {} failed, model unavailable, aborting: {}", page.number(), e.getMessage());
            summary.failed++;
            words.flush();
            send(emitter, "page_error", Map.of("page", page.number(), "error", e.getMessage()));
            throw e;
        } catch (ApiException e) {
            log.warn("Page {} failed: {}", page.number(), e.getMessage());
            pageFailed(emitter, words, summary, page.number(), e.getMessage());
        } catch (RuntimeException e) {
            log.error("Page {} failed unexpectedly", page.number(), e);
            pageFailed(emitter, words, summary, page.number(), "Unexpected error while processing this page");
        }
    }
    private void pageFailed(SseEmitter emitter, WordBuffer words, Summary summary, int number, String message) {
        summary.failed++;
        summary.consecutiveFailures++;
        words.flush();
        send(emitter, "page_error", Map.of("page", number, "error", message));
        if (summary.consecutiveFailures >= maxConsecutiveFailures) {
            throw new ProcessingAbortedException("Stopped after %d consecutive page failures (last error: %s)".formatted(summary.consecutiveFailures, message));
        }
    }
    private void finishWithError(SseEmitter emitter, String message, Summary summary, long startedAt) {
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("error", message);
            data.put("summary", summary.toMap(elapsedMs(startedAt)));
            send(emitter, "error", data);
            emitter.complete();
        } catch (ClientDisconnectedException ignored) {
        }
    }
    private static long elapsedMs(long startedAtNanos) {
        return (System.nanoTime() - startedAtNanos) / 1_000_000;
    }
    private static void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            throw new ClientDisconnectedException();
        }
    }
    private static void requirePdf(Path file) {
        byte[] head = new byte[PDF_MAGIC.length];
        int read;
        try (InputStream in = Files.newInputStream(file)) {
            read = in.readNBytes(head, 0, head.length);
        } catch (IOException e) {
            throw new InvalidPdfException("Uploaded file could not be read", e);
        }
        if (read < PDF_MAGIC.length) {
            throw new InvalidPdfException("File is empty or not a PDF");
        }
        if (!Arrays.equals(head, PDF_MAGIC)) {
            throw new InvalidPdfException("File is not a PDF");
        }
    }
    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("Could not delete temp file {}: {}", file, e.getMessage());
        }
    }
    private static final class Summary {
        int pages;
        int processed;
        int skipped;
        int failed;
        int truncated;
        int looped;
        long promptTokens;
        long outputTokens;
        int consecutiveFailures;
        void pageSucceeded(ModelResult result) {
            processed++;
            consecutiveFailures = 0;
            promptTokens += result.promptTokens();
            outputTokens += result.outputTokens();
            if (result.truncated()) {
                truncated++;
            }
            if (result.looped()) {
                looped++;
            }
        }
        Map<String, Object> toMap(long elapsedMs) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("pages", pages);
            map.put("processed", processed);
            map.put("skipped", skipped);
            map.put("failed", failed);
            map.put("truncated", truncated);
            map.put("looped", looped);
            map.put("promptTokens", promptTokens);
            map.put("outputTokens", outputTokens);
            map.put("elapsedMs", elapsedMs);
            return map;
        }
    }
}