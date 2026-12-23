package com.koushik.krikbuzz;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class LlmClient {
    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper mapper;
    private final String key;

    public LlmClient(ObjectMapper mapper, @Value("${app.llm.key:}") String key) {
        this.mapper = mapper;
        this.key = key.trim();
    }

    public Optional<String> chat(String system, String user) {
        return chat(system, user, "openai/gpt-oss-20b");
    }

    public Optional<String> chat(String system, String user, String model) {
        if (key.isEmpty()) return Optional.empty();
        try {
            String body = mapper.writeValueAsString(Map.of(
                    "model", model, "reasoning_effort", "low",
                    "max_completion_tokens", 2000,
                    "messages", List.of(Map.of("role", "system", "content", system),
                            Map.of("role", "user", "content", user))));
            var request = HttpRequest.newBuilder(URI.create("https://api.groq.com/openai/v1/chat/completions"))
                    .timeout(Duration.ofSeconds(20))
                    .header("Authorization", "Bearer " + key)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("LLM error {}", response.statusCode());
                return Optional.empty();
            }
            String text = mapper.readTree(response.body())
                    .path("choices").path(0).path("message").path("content").asString("").trim();
            return text.isEmpty() ? Optional.empty() : Optional.of(text);
        } catch (Exception e) {
            log.warn("LLM call failed: {}", e.getMessage());
            return Optional.empty();
        }
    }
}