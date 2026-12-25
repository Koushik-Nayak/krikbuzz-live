package com.koushik.krikbuzz;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class Commentator {
    private static final Logger log = LoggerFactory.getLogger(Commentator.class);
    private static final int MAX_ATTEMPTS = 3;

    private static final String PROMPT = """
            You write one short, lively cricket commentary line per input.
            In 'BOWLER to BATTER, result', the first name ALWAYS bowls and the second name ALWAYS bats. Never swap them.
            Rules: use both names; say only what the result says; never say "cannot get it away" or "no run" unless result is no run; never say how a wicket fell; never mention shots, fielders, fours, sixes or boundaries unless the result says FOUR or SIX; no digits.
            Examples:
            Farhan to Aditya, no run. -> Farhan keeps it tight and Aditya cannot get it away.
            Joseph to Vikram, OUT! -> That is the end of Vikram! Joseph strikes.
            Harpreet to Karan, one run. -> Karan works Harpreet's delivery for a quick single.
            Anil to Rahul, FOUR. -> Rahul sends Anil's delivery racing away for FOUR!
            Reply only as JSON {"lines":[...]} in input order.
            """;

    private static final Pattern BANNED = Pattern.compile(
            "\\b(catch|caught|bowled|lbw|stump\\w*|edge\\w*|slip|keeper|fielder|midwicket|pull\\w*|yorker|bouncer|sweep|swept)\\b|\\d",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern BOUNDARY = Pattern.compile("\\b(boundary|four|six|rope)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern FOUR_WORD = Pattern.compile("\\bfour\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SIX_WORD = Pattern.compile("\\bsix\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern NO_RUN_PHRASE = Pattern.compile(
            "\\b(no run|cannot get it away|dot ball)\\b", Pattern.CASE_INSENSITIVE);

    private final Map<String, String> cache = new ConcurrentHashMap<>();
    private final Set<String> missing = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> attempts = new ConcurrentHashMap<>();
    private final JdbcTemplate jdbc;
    private final LlmClient llm;
    private final ObjectMapper mapper;
    private ScheduledExecutorService scheduler;
    private LocalDate day = LocalDate.now();
    private int callsToday;
    @Value("${app.llm.commentary-enabled:true}")
    private boolean commentaryEnabled = true;

    public Commentator(JdbcTemplate jdbc, LlmClient llm, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.llm = llm;
        this.mapper = mapper;
    }

    @PostConstruct
    void start() {
        jdbc.query("SELECT k, line FROM commentary_cache",
                rs -> { cache.put(rs.getString("k"), rs.getString("line")); });
        if (!commentaryEnabled) {
            log.info("Commentary LLM generation disabled; serving cached lines only");
            return;
        }
        // own thread, so a slow AI call never delays the simulator
        scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
        scheduler.scheduleWithFixedDelay(this::fill, 20, 60, TimeUnit.SECONDS);
    }

    @PreDestroy
    void stop() {
        if (scheduler != null) scheduler.shutdownNow();
    }

    public String line(String batter, String bowler, int runs, String extra, boolean wicket) {
        int offBat = runs - (extra == null ? 0 : 1);
        String[] words = {"no run", "one run", "two runs", "three runs", "FOUR", "five runs", "SIX"};
        String result = wicket ? "OUT!" : "wide".equals(extra) ? "wide ball"
                : (extra == null ? "" : "no-ball, ") + words[offBat];
        String key = bowler + " to " + batter + ", " + result + (wicket ? "" : ".");
        String saved = cache.get(key);
        if (saved != null) return saved;
        if (commentaryEnabled && attempts.getOrDefault(key, 0) < MAX_ATTEMPTS) missing.add(key);
        return key;
    }

    static List<String> parseLines(ObjectMapper mapper, String text, int expected) {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end < start) return List.of();
        try {
            var lines = mapper.readTree(text.substring(start, end + 1)).path("lines");
            if (!lines.isArray() || lines.size() != expected) return List.of();
            List<String> out = new ArrayList<>(expected);
            for (int i = 0; i < expected; i++) {
                out.add(lines.path(i).asString("").trim());
            }
            return out;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    // rejects echoes, role swaps, and facts the ball data does not contain
    static boolean valid(String key, String line) {
        String[] parts = key.split(" to |, ");
        if (parts.length < 3) return false;
        String bowler = parts[0], batter = parts[1];
        if (line.isBlank() || line.length() > 120 || line.equalsIgnoreCase(key)) return false;
        if (!line.contains(bowler) || !line.contains(batter) || BANNED.matcher(line).find()) return false;

        String lower = line.toLowerCase(Locale.ROOT);
        String bw = bowler.toLowerCase(Locale.ROOT);
        String bt = batter.toLowerCase(Locale.ROOT);
        if (lower.contains(bt + "'s delivery") || lower.contains(bt + "'s ball")
                || lower.contains("works " + bt + "'s")
                || lower.contains(bw + " sends " + bt)
                || lower.contains(bt + " keeps " + bw)
                || lower.contains(bt + " strikes")
                || lower.contains("dismissed by " + bt)) {
            return false;
        }

        boolean isFour = key.contains("FOUR");
        boolean isSix = key.contains("SIX");
        if (!isFour && !isSix && BOUNDARY.matcher(line).find()) return false;
        if (isFour && SIX_WORD.matcher(line).find()) return false;
        if (isSix && FOUR_WORD.matcher(line).find()) return false;
        if (!key.contains("no run") && NO_RUN_PHRASE.matcher(line).find()) return false;
        if (key.contains("wide ball") && !lower.contains("wide")) return false;
        if (key.contains("no-ball") && !lower.contains("no-ball") && !lower.contains("no ball")) return false;
        return true;
    }

    private void fill() {
        try {
            if (!day.equals(LocalDate.now())) { day = LocalDate.now(); callsToday = 0; }
            List<String> keys = missing.stream().limit(10).toList();
            if (keys.isEmpty() || callsToday >= 40) return;
            callsToday++;
            Optional<String> reply = llm.chat(PROMPT, mapper.writeValueAsString(keys));
            if (reply.isEmpty()) return;
            List<String> parsed = parseLines(mapper, reply.get(), keys.size());
            if (parsed.isEmpty()) {
                log.warn("Commentary: invalid or mismatched reply for {} keys", keys.size());
                return;
            }
            int saved = 0;
            for (int i = 0; i < keys.size(); i++) {
                String k = keys.get(i);
                String line = parsed.get(i);
                if (!valid(k, line)) {
                    if (attempts.merge(k, 1, Integer::sum) >= MAX_ATTEMPTS) {
                        missing.remove(k);
                        log.info("Commentary: giving up after {} attempts for '{}'", MAX_ATTEMPTS, k);
                    }
                    continue;
                }
                jdbc.update("INSERT INTO commentary_cache VALUES (?,?) ON CONFLICT DO NOTHING", k, line);
                cache.put(k, line);
                missing.remove(k);
                attempts.remove(k);
                saved++;
            }
            log.info("Commentary: saved {} of {}", saved, keys.size());
        } catch (Exception e) {
            log.warn("Commentary fill failed: {}", e.getMessage());
        }
    }
}