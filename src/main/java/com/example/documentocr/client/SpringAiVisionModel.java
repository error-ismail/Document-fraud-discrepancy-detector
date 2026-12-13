package com.example.documentocr.client;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import com.example.documentocr.config.AppProperties;
import com.example.documentocr.exception.ApiException;
import com.example.documentocr.exception.ClientDisconnectedException;
import com.example.documentocr.exception.ModelResponseException;
import com.example.documentocr.exception.ModelUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.content.Media;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;
import reactor.core.publisher.Mono;

@Component
public class SpringAiVisionModel implements VisionModel {
    private static final Logger log = LoggerFactory.getLogger(SpringAiVisionModel.class);
    private final ChatModel chatModel;
    private final Duration firstTokenTimeout;
    private final Duration idleTimeout;
    public SpringAiVisionModel(ChatModel chatModel, AppProperties props) {
        this.chatModel = chatModel;
        this.firstTokenTimeout = Duration.ofSeconds(props.model().firstTokenTimeoutSeconds());
        this.idleTimeout = Duration.ofSeconds(props.model().idleTimeoutSeconds());
    }
    @Override
    public ModelResult ask(String prompt, List<byte[]> images, Consumer<String> onToken) {
        List<Media> media = images.stream().map(png -> new Media(MimeTypeUtils.IMAGE_PNG, new ByteArrayResource(png))).toList();
        Prompt request = new Prompt(UserMessage.builder().text(prompt).media(media).build());
        StreamState state = new StreamState();
        chatModel.stream(request).timeout(Mono.delay(firstTokenTimeout), chunk -> Mono.delay(idleTimeout)).doOnNext(chunk -> {
                    state.chunks++;
                    Generation generation = chunk.getResult();
                    if (generation != null) {
                        String piece = generation.getOutput().getText();
                        if (piece != null && !piece.isEmpty()) {
                            state.text.append(piece);
                            onToken.accept(piece);
                        }
                        String reason = generation.getMetadata().getFinishReason();
                        if (reason != null && !reason.isBlank()) {
                            state.finishReason = reason;
                        }
                    }
                    if (chunk.getMetadata() != null) {
                        Usage usage = chunk.getMetadata().getUsage();
                        if (usage != null) {
                            state.promptTokens = keepIfZero(usage.getPromptTokens(), state.promptTokens);
                            state.outputTokens = keepIfZero(usage.getCompletionTokens(), state.outputTokens);
                        }
                    }
                }).onErrorMap(t -> !(t instanceof ApiException) && !(t instanceof ClientDisconnectedException), SpringAiVisionModel::translate).blockLast();
        if (state.chunks == 0) {
            throw new ModelResponseException("Model stream ended unexpectedly");
        }
        return new ModelResult(state.text.toString().strip(), "length".equalsIgnoreCase(state.finishReason), state.promptTokens, state.outputTokens);
    }
    private static ApiException translate(Throwable t) {
        if (t instanceof TimeoutException) {
            log.error("Model call timed out: {}", t.getMessage());
            return new ModelUnavailableException("Model server did not respond in time", t);
        }
        if (hasIoCause(t)) {
            log.error("Model server not reachable: {}", t.getMessage());
            return new ModelUnavailableException("Model server is not reachable", t);
        }
        log.error("Model call failed: {}", t.toString());
        return new ModelResponseException("Model server returned an error", t);
    }
    private static boolean hasIoCause(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof IOException) {
                return true;
            }
        }
        return false;
    }
    private static int keepIfZero(Integer value, int previous) {
        return value == null || value == 0 ? previous : value;
    }
    private static final class StreamState {
        final StringBuilder text = new StringBuilder();
        String finishReason;
        int promptTokens;
        int outputTokens;
        int chunks;
    }
}