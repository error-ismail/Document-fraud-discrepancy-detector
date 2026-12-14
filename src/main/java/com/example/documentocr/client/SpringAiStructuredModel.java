package com.example.documentocr.client;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import com.example.documentocr.config.AppProperties;
import com.example.documentocr.exception.ApiException;
import com.example.documentocr.exception.ModelResponseException;
import com.example.documentocr.exception.ModelUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.content.Media;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Component
public class SpringAiStructuredModel implements StructuredModel {
    private static final Logger log = LoggerFactory.getLogger(SpringAiStructuredModel.class);
    private final ChatModel chatModel;
    private final String model;
    private final int maxOutputTokens;
    private final Duration timeout;
    public SpringAiStructuredModel(ChatModel chatModel, AppProperties props) {
        this.chatModel = chatModel;
        this.model = props.extraction().model();
        this.maxOutputTokens = props.extraction().maxOutputTokens();
        this.timeout = Duration.ofSeconds(props.extraction().timeoutSeconds());
    }
    @Override
    public StructuredResult askJson(String systemPrompt, String userPrompt, List<byte[]> images, Map<String, Object> schema) {
        var options = OllamaChatOptions.builder().format(schema).temperature(0.0).numPredict(maxOutputTokens);
        if (model != null && !model.isBlank()) {
            options.model(model);
        }
        List<Message> messages = new ArrayList<>(2);
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            messages.add(new SystemMessage(systemPrompt));
        }
        List<Media> media = images == null ? List.of() : images.stream().map(png -> new Media(MimeTypeUtils.IMAGE_PNG, new ByteArrayResource(png))).toList();
        messages.add(UserMessage.builder().text(userPrompt).media(media).build());
        Prompt prompt = new Prompt(messages, options.build());
        try {
            ChatResponse response = Mono.fromCallable(() -> chatModel.call(prompt)).subscribeOn(Schedulers.boundedElastic()).timeout(timeout).block();
            if (response == null || response.getResult() == null || response.getResult().getOutput().getText() == null) {
                throw new ModelResponseException("Model returned no content");
            }
            String reason = response.getResult().getMetadata().getFinishReason();
            return new StructuredResult(response.getResult().getOutput().getText(), "length".equalsIgnoreCase(reason));
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            throw translate(e);
        }
    }
    private static ApiException translate(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof TimeoutException) {
                log.error("Extraction model call timed out");
                return new ModelUnavailableException("Model server did not respond in time", t);
            }
            if (c instanceof IOException) {
                log.error("Model server not reachable: {}", t.getMessage());
                return new ModelUnavailableException("Model server is not reachable", t);
            }
        }
        log.error("Extraction model call failed: {}", t.toString());
        return new ModelResponseException("Model server returned an error", t);
    }
}