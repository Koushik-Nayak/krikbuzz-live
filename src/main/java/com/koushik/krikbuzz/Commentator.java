package com.koushik.krikbuzz;

import jakarta.annotation.PostConstruct;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class Commentator {
    private static final String PROMPT = """
            You write one short, lively cricket commentary line per input. In 'X to Y, result', X is the bowler and Y is the batter.
            Rules: use both names; say only what the result says; never say how a wicket fell; never mention shots, fielders, fours, sixes or boundaries unless the result says FOUR or SIX; no digits.
            Examples:
            Farhan to Aditya, no run. -> Farhan keeps it tight and Aditya cannot get it away.
            Joseph to Vikram, OUT! -> That is the end of Vikram! Joseph strikes.
            Harpreet to Karan, one run. -> Karan works Harpreet's delivery for a quick single.
            Anil to Rahul, FOUR. -> Rahul sends Anil's delivery racing away for FOUR!
            Reply only as JSON {"lines":[...]} in input order.
            """;
    private static final Pattern BANNED = Pattern.compile(
            "\\b(catch|caught|lbw|stump\\w*|edge\\w*|slip|keeper|fielder|midwicket|pull\\w*|yorker|bouncer|sweep|swept)\\b|\\d",
            Pattern.CASE_INSENSITIVE);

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
                .scheduleWithFixedDelay(this::fill, 20, 60, TimeUnit.SECONDS);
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

    // rejects echoes and anything that adds facts the ball data does not contain
    private static boolean valid(String key, String line) {
        String[] parts = key.split(" to |, ");
        if (line.isBlank() || line.length() > 120 || line.equalsIgnoreCase(key)) return false;
        if (!line.contains(parts[0]) || !line.contains(parts[1]) || BANNED.matcher(line).find()) return false;
        boolean big = key.contains("FOUR") || key.contains("SIX");
        return big || !line.toLowerCase().matches(".*\\b(boundary|four|six|rope)\\b.*");
    }

    private void fill() {
        try {
            if (!day.equals(LocalDate.now())) { day = LocalDate.now(); callsToday = 0; }
            List<String> keys = missing.stream().limit(10).toList();
            if (keys.isEmpty() || callsToday >= 40) return;
            callsToday++;
            Optional<String> reply = llm.chat(PROMPT, mapper.writeValueAsString(keys));
            if (reply.isEmpty()) return;
            String text = reply.get();
            int start = text.indexOf('{'), end = text.lastIndexOf('}');
            if (start < 0 || end < start) return;
            var lines = mapper.readTree(text.substring(start, end + 1)).path("lines");
            if (lines.size() != keys.size()) {
                System.out.println("Commentary: wrong count " + lines.size());
                return;
            }
            int saved = 0;
            for (int i = 0; i < keys.size(); i++) {
                String line = lines.path(i).asString("").trim();
                if (!valid(keys.get(i), line)) continue;
                jdbc.update("INSERT INTO commentary_cache VALUES (?,?) ON CONFLICT DO NOTHING",
                        keys.get(i), line);
                cache.put(keys.get(i), line);
                missing.remove(keys.get(i));
                saved++;
            }
            System.out.println("Commentary: saved " + saved + " of " + keys.size());
        } catch (Exception e) {
            System.err.println("Commentary fill failed: " + e.getMessage());
        }
    }
}
