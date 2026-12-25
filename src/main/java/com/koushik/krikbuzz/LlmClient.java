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
    private static final String PRIMARY_MODEL = "openai/gpt-oss-20b";
    private static final String FALLBACK_MODEL = "openai/gpt-oss-120b";

    private record Result(int status, Optional<String> text) {}

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper mapper;
    private final String key;

    public LlmClient(ObjectMapper mapper, @Value("${app.llm.key:}") String key) {
        this.mapper = mapper;
        this.key = key.trim();
    }

    public Optional<String> chat(String system, String user) {
        if (key.isEmpty()) return Optional.empty();
        Result primary = send(system, user, PRIMARY_MODEL);
        // Only fall back on quota/rate-limit (fast response), never double a 20s timeout
        if (primary.status() == 429) {
            return send(system, user, FALLBACK_MODEL).text();
        }
        return primary.text();
    }

    public Optional<String> chat(String system, String user, String model) {
        if (key.isEmpty()) return Optional.empty();
        return send(system, user, model).text();
    }

    private Result send(String system, String user, String model) {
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
                String retryAfter = response.headers().firstValue("retry-after").orElse("-");
                log.warn("LLM error {} on {} (retry-after={})", response.statusCode(), model, retryAfter);
                return new Result(response.statusCode(), Optional.empty());
            }
            String text = mapper.readTree(response.body())
                    .path("choices").path(0).path("message").path("content").asString("").trim();
            return new Result(200, text.isEmpty() ? Optional.empty() : Optional.of(text));
        } catch (Exception e) {
            log.warn("LLM call failed on {}: {}", model, e.getMessage());
            return new Result(0, Optional.empty());
        }
    }
}
