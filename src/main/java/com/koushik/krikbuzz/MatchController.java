package com.koushik.krikbuzz;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class MatchController {

    private final MatchHub hub;

    public MatchController(MatchHub hub) {
        this.hub = hub;
    }

    @GetMapping("/api/matches")
    public List<Map<String, String>> matches() {
        return List.of(Map.of(
                "id", "demo",
                "title", "Mysuru Lions vs Bengaluru Hawks",
                "status", "live"));
    }

    @GetMapping("/api/matches/{id}/balls")
    public Map<String, List<Ball>> balls(@PathVariable String id,
                                         @RequestParam(defaultValue = "0") long since) {
        if (!"demo".equals(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return Map.of("balls", hub.since(Math.max(0L, since)));
    }
}
