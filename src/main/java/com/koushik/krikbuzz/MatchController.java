package com.koushik.krikbuzz;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class MatchController {

    public record SimulateRequest(String outcome) {
    }

    private final MatchHub hub;
    private final Simulator simulator;

    public MatchController(MatchHub hub, Simulator simulator) {
        this.hub = hub;
        this.simulator = simulator;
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

    @PostMapping("/api/matches/{id}/simulate")
    public ResponseEntity<Map<String, Object>> simulate(
            @PathVariable String id,
            @RequestBody(required = false) SimulateRequest req,
            HttpServletRequest request) {
        UserRepository.PublicUser admin = AuthFilter.requireAdmin(request);
        if (!"demo".equals(id)) {
            throw new AuthFilter.ApiException(404, "Match not found");
        }
        String outcome = req == null ? null : req.outcome();
        Ball delivered = simulator.simulateNext(outcome);
        return ResponseEntity.ok(Map.of(
                "ball", delivered,
                "simulatedBy", admin.username()));
    }
}
