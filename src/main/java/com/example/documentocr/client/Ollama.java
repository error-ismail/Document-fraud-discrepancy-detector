
package com.example.documentocr.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import com.example.documentocr.exception.ModelResponseException;
import com.example.documentocr.exception.ModelUnavailableException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

@Component
public class Ollama implements VisionModel {
    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String model;
    private final int numCtx;
    private final int numPredict;
    private final String keepAlive;
    public Ollama(
            RestClient ollamaRestClient, ObjectMapper objectMapper, @Value("${ollama.model}") String model,
            @Value("${ollama.num-ctx:8192}") int numCtx, @Value("${ollama.num-predict:2048}") int numPredict, @Value("${ollama.keep-alive:30m}") String keepAlive) {
        this.restClient = ollamaRestClient;
        this.objectMapper = objectMapper;
        this.model = model;
        this.numCtx = numCtx;
        this.numPredict = numPredict;
        this.keepAlive = keepAlive;
    }
    @Override
    public ModelResult ask(
            String prompt,
            List<byte[]> images,
            Consumer<String> onToken) {
        List<String> encodedImages = images.stream().map(image -> Base64.getEncoder().encodeToString(image)).toList();
        Map<String, Object> message = Map.of("role", "user", "content", prompt, "images", encodedImages
        );
        Map<String, Object> options = Map.of("num_ctx", numCtx, "num_predict", numPredict
        );

        Map<String, Object> request = Map.of("model", model, "messages", List.of(message), "stream", true, "keep_alive", keepAlive, "options", options
        );
        try {
            return restClient.post().uri("/api/chat").contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_NDJSON).body(request).exchange((req, response) -> {
                        if (response.getStatusCode().isError()) {
                            throw new ModelResponseException("Ollama returned HTTP " + response.getStatusCode().value());
                        }
                        return readStream(response.getBody(), onToken);
                    });
        } catch (ResourceAccessException e) {
            throw new ModelUnavailableException("Could not connect to Ollama", e);
        }
    }
    private ModelResult readStream(
            java.io.InputStream input,
            Consumer<String> onToken) {
        StringBuilder fullText = new StringBuilder();
        AtomicBoolean completed = new AtomicBoolean(false);
        int promptTokens = 0;
        int outputTokens = 0;
        boolean truncated = false;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode chunk = objectMapper.readTree(line);
                String content = chunk.path("message").path("content").asText("");
                if (!content.isEmpty()) {
                    fullText.append(content);
                    onToken.accept(content);
                }
                if (chunk.path("done").asBoolean()) {
                    completed.set(true);
                    promptTokens = chunk.path("prompt_eval_count").asInt(0);
                    outputTokens = chunk.path("eval_count").asInt(0);
                    truncated = "length".equals(chunk.path("done_reason").asText());
                    break;
                }
            }
        } catch (IOException e) {
            throw new ModelResponseException("Could not read Ollama response", e);
        }
        if (!completed.get()) {
            throw new ModelResponseException("Ollama response ended unexpectedly");
        }
        return new ModelResult(fullText.toString(), truncated, promptTokens, outputTokens
        );
    }
}
