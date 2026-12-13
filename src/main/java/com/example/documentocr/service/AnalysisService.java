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
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import com.example.documentocr.client.ModelResult;
import com.example.documentocr.client.VisionModel;
import com.example.documentocr.config.AppProperties;
import com.example.documentocr.exception.ApiException;
import com.example.documentocr.exception.ClientDisconnectedException;
import com.example.documentocr.exception.InvalidPdfException;
import com.example.documentocr.exception.ModelUnavailableException;
import com.example.documentocr.exception.ProcessingAbortedException;
import com.example.documentocr.exception.ServiceBusyException;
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
    private final ScheduledExecutorService scheduler;
    private final int maxConsecutiveFailures;
    private final long timeoutMillis;
    private final long keepAliveSeconds;
    public AnalysisService(PdfRenderer pdfRenderer, VisionModel modelClient, @Qualifier("analysisExecutor") ExecutorService executor, @Qualifier("keepAliveScheduler") ScheduledExecutorService scheduler, AppProperties props) {
        this.pdfRenderer = pdfRenderer;
        this.modelClient = modelClient;
        this.executor = executor;
        this.scheduler = scheduler;
        this.maxConsecutiveFailures = props.model().maxConsecutiveFailures();
        this.timeoutMillis = Duration.ofMinutes(props.streaming().timeoutMinutes()).toMillis();
        this.keepAliveSeconds = props.streaming().keepAliveSeconds();
    }
    public SseEmitter analyze(Path pdf, String prompt) {
        boolean handedOver = false;
        Job job = null;
        try {
            requirePdf(pdf);
            int pageCount = pdfRenderer.pageCount(pdf);
            if (pageCount == 0) {
                throw new InvalidPdfException("PDF has no pages");
            }
            SseEmitter emitter = new SseEmitter(timeoutMillis);
            Job queued = new Job(pdf, prompt, emitter);
            job = queued;
            emitter.onCompletion(queued::cancel);
            emitter.onTimeout(queued::cancel);
            emitter.onError(t -> queued.cancel());
            queued.heartbeat = scheduler.scheduleWithFixedDelay(queued::sendKeepAlive, keepAliveSeconds, keepAliveSeconds, TimeUnit.SECONDS);
            executor.execute(() -> run(queued));
            handedOver = true;
            return emitter;
        } catch (RejectedExecutionException e) {
            log.warn("Request rejected: all workers are busy and the queue is full");
            throw new ServiceBusyException("Server is busy, please retry shortly");
        } finally {
            if (!handedOver) {
                if (job != null) {
                    job.cancel();
                }
                deleteQuietly(pdf);
            }
        }
    }
    private void run(Job job) {
        MDC.put("requestId", UUID.randomUUID().toString().substring(0, 8));
        try {
            if (job.isCancelled()) {
                log.info("Client left while the request was queued, skipped");
                return;
            }
            execute(job.pdf, job.prompt, new SseSink(job.emitter), job::isCancelled);
        } finally {
            job.cancel();
            deleteQuietly(job.pdf);
            MDC.remove("requestId");
        }
    }
    void execute(Path pdf, String prompt, EventSink out, BooleanSupplier cancelled) {
        long startedAt = System.nanoTime();
        Summary summary = new Summary();
        // Pages are rendered lazily: one page is rendered, sent to the model and released before the next one is touched.
        try (PdfSession session = pdfRenderer.open(pdf)) {
            summary.pages = session.pageCount();
            for (int index = 0; index < summary.pages; index++) {
                if (cancelled.getAsBoolean()) {
                    log.info("Client disconnected, stopped before page {}", index + 1);
                    return;
                }
                processPage(out, session, index, prompt, summary);
            }
            out.send("done", summary.toMap(elapsedMs(startedAt)));
            out.complete();
            log.info("Completed in {} s: {}", elapsedMs(startedAt) / 1000, summary.toMap(elapsedMs(startedAt)));
        } catch (ClientDisconnectedException e) {
            log.info("Client disconnected, stopped processing");
        } catch (ApiException e) {
            log.warn("Request failed: {}", e.getMessage());
            finishWithError(out, e.getMessage(), summary, startedAt);
        } catch (RuntimeException e) {
            log.error("Request failed unexpectedly", e);
            finishWithError(out, "Unexpected error", summary, startedAt);
        }
    }
    private void processPage(EventSink out, PdfSession session, int index, String prompt, Summary summary) {
        int number = index + 1;
        RenderedPage page = renderOrNull(out, session, index, summary);
        if (page == null) {
            return;
        }
        if (page.blank()) {
            log.info("Page {} is blank, skipped", number);
            summary.skipped++;
            out.send("page_skipped", Map.of("page", number, "reason", "blank"));
            return;
        }
        out.send("page_start", Map.of("page", number));
        streamPage(out, page, prompt, summary);
    }
    private RenderedPage renderOrNull(EventSink out, PdfSession session, int index, Summary summary) {
        int number = index + 1;
        try {
            return session.render(index);
        } catch (ApiException e) {
            log.warn("Page {} could not be rendered: {}", number, e.getMessage());
            summary.failed++;
            out.send("page_error", Map.of("page", number, "error", e.getMessage()));
        } catch (RuntimeException e) {
            log.error("Page {} could not be rendered", number, e);
            summary.failed++;
            out.send("page_error", Map.of("page", number, "error", "Page could not be rendered"));
        }
        return null;
    }
    private void streamPage(EventSink out, RenderedPage page, String prompt, Summary summary) {
        WordBuffer words = new WordBuffer(w -> out.send("token", Map.of("text", w)));
        try {
            ModelResult result = modelClient.ask(prompt, List.of(page.png()), words::accept);
            words.flush();
            long tokensPerSecond = result.elapsedMs() > 0 ? result.outputTokens() * 1000L / result.elapsedMs() : 0;
            log.info("Page {} done: promptTokens={}, outputTokens={}, {} ms (~{} output tok/s overall), truncated={}, looped={}", page.number(), result.promptTokens(), result.outputTokens(), result.elapsedMs(), tokensPerSecond, result.truncated(), result.looped());
            summary.pageSucceeded(result);
            out.send("page_end", Map.of("page", page.number(), "truncated", result.truncated(), "looped", result.looped()));
        } catch (ClientDisconnectedException e) {
            throw e;
        } catch (ModelUnavailableException e) {
            log.warn("Page {} failed, model unavailable, aborting: {}", page.number(), e.getMessage());
            summary.failed++;
            words.flush();
            out.send("page_error", Map.of("page", page.number(), "error", e.getMessage()));
            throw e;
        } catch (ApiException e) {
            log.warn("Page {} failed: {}", page.number(), e.getMessage());
            pageFailed(out, words, summary, page.number(), e.getMessage());
        } catch (RuntimeException e) {
            log.error("Page {} failed unexpectedly", page.number(), e);
            pageFailed(out, words, summary, page.number(), "Unexpected error while processing this page");
        }
    }
    private void pageFailed(EventSink out, WordBuffer words, Summary summary, int number, String message) {
        summary.failed++;
        summary.consecutiveFailures++;
        words.flush();
        out.send("page_error", Map.of("page", number, "error", message));
        if (summary.consecutiveFailures >= maxConsecutiveFailures) {
            throw new ProcessingAbortedException("Stopped after %d consecutive page failures (last error: %s)".formatted(summary.consecutiveFailures, message));
        }
    }
    private void finishWithError(EventSink out, String message, Summary summary, long startedAt) {
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("error", message);
            data.put("summary", summary.toMap(elapsedMs(startedAt)));
            out.send("error", data);
            out.complete();
        } catch (ClientDisconnectedException ignored) {
        }
    }
    private static long elapsedMs(long startedAtNanos) {
        return (System.nanoTime() - startedAtNanos) / 1_000_000;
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
    private static final class Job {
        final Path pdf;
        final String prompt;
        final SseEmitter emitter;
        volatile boolean cancelled;
        volatile ScheduledFuture<?> heartbeat;
        Job(Path pdf, String prompt, SseEmitter emitter) {
            this.pdf = pdf;
            this.prompt = prompt;
            this.emitter = emitter;
        }
        boolean isCancelled() {
            return cancelled;
        }
        void cancel() {
            cancelled = true;
            ScheduledFuture<?> h = heartbeat;
            if (h != null) {
                h.cancel(false);
            }
        }
        void sendKeepAlive() {
            try {
                emitter.send(SseEmitter.event().comment("keep-alive"));
            } catch (IOException | IllegalStateException e) {
                cancel();
            }
        }
    }
    private static final class SseSink implements EventSink {
        private final SseEmitter emitter;
        SseSink(SseEmitter emitter) {
            this.emitter = emitter;
        }
        @Override
        public void send(String event, Object data) {
            try {
                emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException e) {
                throw new ClientDisconnectedException();
            }
        }
        @Override
        public void complete() {
            emitter.complete();
        }
    }
}