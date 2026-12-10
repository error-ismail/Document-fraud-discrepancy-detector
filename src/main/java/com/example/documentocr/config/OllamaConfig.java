
package com.example.documentocr.config;

import java.time.Duration;
import java.net.http.HttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class OllamaConfig {
    @Bean
    public RestClient ollamaRestClient(
            RestClient.Builder builder,
            @Value("${ollama.base-url}") String baseUrl,
            @Value("${ollama.read-timeout-seconds:600}") int timeout) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(timeout));
        return builder.baseUrl(baseUrl).requestFactory(factory).build();
    }
}
