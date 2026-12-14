package com.example.documentocr.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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
import com.example.documentocr.dto.AnalysisResponse;
import com.example.documentocr.dto.InvoiceResponse;
import com.example.documentocr.dto.PageResult;
import com.example.documentocr.dto.ProformaInvoice;
import com.example.documentocr.exception.ApiException;
import com.example.documentocr.exception.ClientDisconnectedException;
import com.example.documentocr.exception.InvalidPdfException;
import com.example.documentocr.exception.ModelUnavailableException;
import com.example.documentocr.exception.ProcessingAbortedException;
import com.example.documentocr.exception.ServiceBusyException;
import com.example.documentocr.service.invoice.InvoiceAssembler;
import com.example.documentocr.service.invoice.InvoicePageExtractor;
import com.example.documentocr.service.invoice.PageData;
import com.example.documentocr.service.pdf.PdfRenderer;
import com.example.documentocr.service.pdf.PdfSession;
import com.example.documentocr.service.pdf.RenderedPage;
import com.example.documentocr.store.DocumentStore;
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
    private final DocumentStore store;
    private final InvoicePageExtractor extractor;
    private final InvoiceAssembler assembler;
    private final String userPrompt;
    private final ExecutorService executor;
    private final ScheduledExecutorService scheduler;
    private final int maxConsecutiveFailures;
    private final long timeoutMillis;
    private final long keepAliveSeconds;
    public AnalysisService(PdfRenderer pdfRenderer, VisionModel modelClient, DocumentStore store, InvoicePageExtractor extractor, InvoiceAssembler assembler, @Qualifier("analysisExecutor") ExecutorService executor, @Qualifier("keepAliveScheduler") ScheduledExecutorService scheduler, AppProperties props) {
        this.pdfRenderer = pdfRenderer;
        this.modelClient = modelClient;
        this.store = store;
        this.extractor = extractor;
        this.assembler = assembler;
        this.userPrompt = props.model().userPrompt();
        this.executor = executor;
        this.scheduler = scheduler;
        this.maxConsecutiveFailures = props.model().maxConsecutiveFailures();
        this.timeoutMillis = Duration.ofMinutes(props.streaming().timeoutMinutes()).toMillis();
        this.keepAliveSeconds = props.streaming().keepAliveSeconds();
    }
    public SseEmitter analyze(Path pdf) {
        boolean handedOver = false;
        boolean placeholderSaved = false;
        Job job = null;
        String documentId = UUID.randomUUID().toString();
        try {
            requirePdf(pdf);
            int pageCount = pdfRenderer.pageCount(pdf);
            if (pageCount == 0) {
                throw new InvalidPdfException("PDF has no pages");
            }
            store.save(new AnalysisResponse(documentId, AnalysisResponse.PROCESSING, pageCount, Instant.now(), null, List.of()));
            placeholderSaved = true;
            SseEmitter emitter = new SseEmitter(timeoutMillis);
            Job queued = new Job(documentId, pdf, emitter);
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
                if (placeholderSaved) {
                    store.discard(documentId);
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
                store.discard(job.documentId);
                return;
            }
            execute(job.documentId, job.pdf, new SseSink(job.emitter), job::isCancelled);
        } finally {
            job.cancel();
            deleteQuietly(job.pdf);
            MDC.remove("requestId");
        }
    }
    void execute(String documentId, Path pdf, EventSink out, BooleanSupplier cancelled) {
        long startedAt = System.nanoTime();
        Summary summary = new Summary(documentId);
        try (PdfSession session = pdfRenderer.open(pdf)) {
            summary.pages = session.pageCount();
            out.send("started", Map.of("documentId", documentId, "pages", summary.pages));
            for (int index = 0; index < summary.pages; index++) {
                if (cancelled.getAsBoolean()) {
                    log.info("Client disconnected, stopped before page {}", index + 1);
                    persist(summary, AnalysisResponse.CANCELLED);
                    return;
                }
                processPage(out, session, index, summary);
            }
            String status = summary.finalStatus();
            store.save(summary.toResponse(status));
            summary.saved = true;
            if (!AnalysisResponse.FAILED.equals(status)) {
                List<ProformaInvoice> invoices = extractInvoices(out, summary, cancelled);
                out.send("result", new InvoiceResponse(invoices));
            }
            long tookMs = elapsedMs(startedAt);
            out.send("done", summary.toMap(status, tookMs));
            out.complete();
            log.info("Finished as {} in {} s: {}", status, tookMs / 1000, summary.toMap(status, tookMs));
        } catch (ClientDisconnectedException e) {
            log.info("Client disconnected, stopped processing");
            persist(summary, AnalysisResponse.CANCELLED);
        } catch (ApiException e) {
            log.warn("Request failed: {}", e.getMessage());
            persist(summary, AnalysisResponse.FAILED);
            finishWithError(out, e.getMessage(), summary, startedAt);
        } catch (RuntimeException e) {
            log.error("Request failed unexpectedly", e);
            persist(summary, AnalysisResponse.FAILED);
            finishWithError(out, "Unexpected error", summary, startedAt);
        }
    }
    private void persist(Summary summary, String status) {
        if (summary.saved) {
            return;
        }
        try {
            store.save(summary.toResponse(status));
            summary.saved = true;
        } catch (RuntimeException e) {
            log.error("Could not store extracted text of {}", summary.documentId, e);
        }
    }
    private void processPage(EventSink out, PdfSession session, int index, Summary summary) {
        int number = index + 1;
        RenderedPage page = renderOrNull(out, session, index, summary);
        if (page == null) {
            return;
        }
        if (page.blank()) {
            log.info("Page {} is blank, skipped", number);
            summary.skipped++;
            summary.results.add(new PageResult(number, PageResult.BLANK, "", false, false));
            out.send("page_skipped", Map.of("page", number, "reason", "blank"));
            return;
        }
        out.send("page_start", Map.of("page", number));
        streamPage(out, page, summary);
    }
    /** Stored page text -> structured per page -> grouped into invoices. */
    private List<ProformaInvoice> extractInvoices(EventSink out, Summary summary, BooleanSupplier cancelled) {
        List<PageResult> readable = summary.results.stream().filter(r -> PageResult.OK.equals(r.status()) && r.text() != null && !r.text().isBlank()).toList();
        if (readable.isEmpty()) {
            return List.of();
        }
        out.send("extract_start", Map.of("pages", readable.size()));
        List<PageData> pages = new ArrayList<>();
        int extracted = 0;
        for (PageResult r : summary.results) {
            if (PageResult.FAILED.equals(r.status())) {
                pages.add(PageData.failed(r.page(), "text of this page could not be read"));
                continue;
            }
            if (!readable.contains(r)) {
                continue;
            }
            if (cancelled.getAsBoolean()) {
                throw new ClientDisconnectedException();
            }
            List<String> notes = new ArrayList<>();
            if (r.looped()) {
                notes.add("page %d: OCR output started repeating and was stopped; content may be incomplete".formatted(r.page()));
            } else if (r.truncated()) {
                notes.add("page %d: OCR output hit the length limit; later text may be missing".formatted(r.page()));
            }
            try {
                PageData data = extractor.extract(r.page(), r.text(), notes);
                pages.add(data);
                extracted++;
                out.send("extract_page", Map.of("page", r.page(), "items", data.items().size()));
            } catch (ClientDisconnectedException | ModelUnavailableException e) {
                throw e;
            } catch (RuntimeException e) {
                String reason = e instanceof ApiException ? e.getMessage() : "unexpected error";
                log.warn("Page {} could not be structured: {}", r.page(), reason);
                pages.add(PageData.failed(r.page(), reason));
                out.send("extract_error", Map.of("page", r.page(), "error", reason));
            }
        }
        if (extracted == 0) {
            throw new ProcessingAbortedException("Invoice extraction failed for every page");
        }
        return assembler.assemble(pages);
    }
    private RenderedPage renderOrNull(EventSink out, PdfSession session, int index, Summary summary) {
        int number = index + 1;
        try {
            return session.render(index);
        } catch (ApiException e) {
            log.warn("Page {} could not be rendered: {}", number, e.getMessage());
            summary.failed++;
            summary.results.add(failedPage(number));
            out.send("page_error", Map.of("page", number, "error", e.getMessage()));
        } catch (RuntimeException e) {
            log.error("Page {} could not be rendered", number, e);
            summary.failed++;
            summary.results.add(failedPage(number));
            out.send("page_error", Map.of("page", number, "error", "Page could not be rendered"));
        }
        return null;
    }
    private void streamPage(EventSink out, RenderedPage page, Summary summary) {
        WordBuffer words = new WordBuffer(w -> out.send("token", Map.of("text", w)));
        try {
            ModelResult result = modelClient.ask(userPrompt, List.of(page.png()), words::accept);
            words.flush();
            long tokensPerSecond = result.elapsedMs() > 0 ? result.outputTokens() * 1000L / result.elapsedMs() : 0;
            log.info("Page {} done: promptTokens={}, outputTokens={}, {} ms (~{} output tok/s overall), truncated={}, looped={}", page.number(), result.promptTokens(), result.outputTokens(), result.elapsedMs(), tokensPerSecond, result.truncated(), result.looped());
            summary.pageSucceeded(result);
            summary.results.add(new PageResult(page.number(), PageResult.OK, result.text(), result.truncated(), result.looped()));
            out.send("page_end", Map.of("page", page.number(), "truncated", result.truncated(), "looped", result.looped()));
        } catch (ClientDisconnectedException e) {
            throw e;
        } catch (ModelUnavailableException e) {
            log.warn("Page {} failed, model unavailable, aborting: {}", page.number(), e.getMessage());
            summary.failed++;
            summary.results.add(failedPage(page.number()));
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
        summary.results.add(failedPage(number));
        words.flush();
        out.send("page_error", Map.of("page", number, "error", message));
        if (summary.consecutiveFailures >= maxConsecutiveFailures) {
            throw new ProcessingAbortedException("Stopped after %d consecutive page failures (last error: %s)".formatted(summary.consecutiveFailures, message));
        }
    }
    private static PageResult failedPage(int number) {
        return new PageResult(number, PageResult.FAILED, "", false, false);
    }
    private void finishWithError(EventSink out, String message, Summary summary, long startedAt) {
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("error", message);
            data.put("summary", summary.toMap(AnalysisResponse.FAILED, elapsedMs(startedAt)));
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
        final String documentId;
        final Instant createdAt = Instant.now();
        final List<PageResult> results = new ArrayList<>();
        boolean saved;
        int pages;
        int processed;
        int skipped;
        int failed;
        int truncated;
        int looped;
        long promptTokens;
        long outputTokens;
        int consecutiveFailures;
        Summary(String documentId) {
            this.documentId = documentId;
        }
        AnalysisResponse toResponse(String status) {
            return new AnalysisResponse(documentId, status, pages, createdAt, null, List.copyOf(results));
        }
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
        String finalStatus() {
            if (failed == 0) {
                return AnalysisResponse.COMPLETED;
            }
            return processed == 0 ? AnalysisResponse.FAILED : AnalysisResponse.PARTIAL;
        }
        Map<String, Object> toMap(String status, long elapsedMs) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("documentId", documentId);
            map.put("status", status);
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
        final String documentId;
        final Path pdf;
        final SseEmitter emitter;
        volatile boolean cancelled;
        volatile ScheduledFuture<?> heartbeat;
        Job(String documentId, Path pdf, SseEmitter emitter) {
            this.documentId = documentId;
            this.pdf = pdf;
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