package com.koushik.krikbuzz;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/matches/{id}")
public class PredictionController {

    public record PredictionRequest(Integer innings, Integer over, String bucket) {
    }

    private final Simulator simulator;
    private final PredictionRepository predictions;

    public PredictionController(Simulator simulator, PredictionRepository predictions) {
        this.simulator = simulator;
        this.predictions = predictions;
    }

    @PostMapping("/predictions")
    public ResponseEntity<Map<String, Object>> predict(@PathVariable String id,
            @RequestBody(required = false) PredictionRequest body, HttpServletRequest request) {
        var user = AuthFilter.requireUser(request);
        checkMatch(id);
        int bucket = body == null || body.bucket() == null ? -1 : switch (body.bucket()) {
            case "0-5" -> 0;
            case "6-10" -> 1;
            case "11+" -> 2;
            default -> -1;
        };
        if (body == null || bucket < 0 || body.innings() == null || body.over() == null) {
            throw new AuthFilter.ApiException(400, "Send innings, over and bucket (0-5, 6-10, 11+)");
        }
        if (body.innings() < 1 || body.innings() > 2 || body.over() < 1 || body.over() > 20) {
            throw new AuthFilter.ApiException(400, "Innings must be 1-2 and over 1-20");
        }
        simulator.predict(user.id(), body.innings(), body.over(), bucket);
        return ResponseEntity.status(201).body(Map.of("innings", body.innings(),
                "over", body.over(), "bucket", body.bucket()));
    }

    @GetMapping("/leaderboard")
    public Map<String, List<Map<String, Object>>> leaderboard(@PathVariable String id) {
        checkMatch(id);
        return Map.of("leaderboard", predictions.leaderboard());
    }

    private void checkMatch(String id) {
        if (!"demo".equals(id)) {
            throw new AuthFilter.ApiException(404, "Match not found");
        }
    }
}
