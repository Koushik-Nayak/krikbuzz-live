package com.koushik.krikbuzz;

import jakarta.annotation.PostConstruct;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class Commentator {
    private final Map<String, String> cache = new ConcurrentHashMap<>();
    private final Set<String> missing = ConcurrentHashMap.newKeySet();
    private final JdbcTemplate jdbc;
    private final LlmClient llm;
    private final ObjectMapper mapper;
    private LocalDate day = LocalDate.now();
    private int callsToday;

    public Commentator(JdbcTemplate jdbc, LlmClient llm, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.llm = llm;
        this.mapper = mapper;
    }

    @PostConstruct
    void start() {
        jdbc.query("SELECT k, line FROM commentary_cache",
                rs -> { cache.put(rs.getString("k"), rs.getString("line")); });
        // own thread, so a slow AI call never delays the simulator
        Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory())
                .scheduleWithFixedDelay(this::fill, 30, 120, TimeUnit.SECONDS);
    }

    public String line(String batter, String bowler, int runs, String extra, boolean wicket) {
        int offBat = runs - (extra == null ? 0 : 1);
        String[] words = {"no run", "one run", "two runs", "three runs", "FOUR", "five runs", "SIX"};
        String result = wicket ? "OUT!" : "wide".equals(extra) ? "wide ball"
                : (extra == null ? "" : "no-ball, ") + words[offBat];
        String key = bowler + " to " + batter + ", " + result + (wicket ? "" : ".");
        String saved = cache.get(key);
        if (saved != null) return saved;
        missing.add(key);
        return key;
    }

    private void fill() {
        try {
            if (!day.equals(LocalDate.now())) { day = LocalDate.now(); callsToday = 0; }
            List<String> keys = missing.stream().limit(10).toList();
            if (keys.isEmpty() || callsToday >= 30) return;
            callsToday++;
            System.out.println("Commentary: asking for " + keys.size() + " lines");
            llm.chat("Rewrite each input as one short lively cricket commentary line. In 'X to Y', X is the bowler and Y is the batter. Keep both names and the exact result. Invent no shot or fielder. "
                    + "No digits, scores or extra events. Reply only as JSON: {\"lines\":[...]} in input order.",
                    mapper.writeValueAsString(keys)).ifPresent(text -> {
                var lines = mapper.readTree(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1)).path("lines");
                if (lines.size() != keys.size()) {
                    System.out.println("Commentary: wrong count " + lines.size());
                    return;
                }
                for (int i = 0; i < keys.size(); i++) {
                    String line = lines.path(i).asString("");
                    if (line.isBlank()) continue;
                    jdbc.update("INSERT INTO commentary_cache VALUES (?,?) ON CONFLICT DO NOTHING",
                            keys.get(i), line);
                    cache.put(keys.get(i), line);
                    missing.remove(keys.get(i));
                }
            });
        } catch (Exception e) {
            System.err.println("Commentary fill failed: " + e.getMessage());
        }
    }
}
