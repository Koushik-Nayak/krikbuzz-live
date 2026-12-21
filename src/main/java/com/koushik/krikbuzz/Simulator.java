package com.koushik.krikbuzz;

import java.util.Locale;
import java.util.Random;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class Simulator {

    private static final Logger log = LoggerFactory.getLogger(Simulator.class);

    private static final String[] BATTERS = {
        "Arjun", "Rahul", "Vikram", "Sameer", "Nikhil",
        "Karan", "Aditya", "Manish", "Ravi", "Imran", "Deepak"
    };
    private static final String[] BOWLERS = {"Suresh", "Anil", "Farhan", "Joseph", "Harpreet"};
    private static final int[] RUNS = {0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 2, 2, 4, 4, 6};

    private final MatchHub hub;
    private final BallRepository repository;
    private Random random = new Random(42);
    private long seq;
    private int matchNo = 1;
    private int innings = 1;
    private int target;
    private int runs;
    private int wickets;
    private int legalBalls;
    private int striker = 0;
    private int nonStriker = 1;

    private final PredictionRepository predictions;
    private final Commentator commentator;

    public Simulator(MatchHub hub, BallRepository repository, PredictionRepository predictions, Commentator commentator) {
        this.commentator = commentator;
        this.predictions = predictions;
        this.hub = hub;
        this.repository = repository;
        restoreFromDb();
    }

    private void restoreFromDb() {
        repository.loadState().ifPresent(state -> {
            this.seq = state.seq();
            this.matchNo = state.matchNo();
            this.innings = state.innings();
            this.target = state.target();
            this.runs = state.runs();
            this.wickets = state.wickets();
            this.legalBalls = state.legalBalls();
            this.striker = state.striker();
            this.nonStriker = state.nonStriker();
            this.random = new Random(42L + state.seq());
            log.info("Resumed demo match at seq={} (match {}, innings {}, {}/{} in {}.{} overs)",
                    seq, matchNo, innings, runs, wickets, legalBalls / 6, legalBalls % 6);
        });
    }

    @Scheduled(fixedRate = 2500)
    public synchronized void bowl() {
        bowlInternal(null);
    }

    public synchronized Ball simulateNext(String outcome) {
        String normalized = outcome == null ? null : outcome.trim().toLowerCase(Locale.ROOT);
        Ball delivered = bowlInternal(normalized);
        if (delivered == null) {
            throw new AuthFilter.ApiException(500, "Failed to persist simulated ball");
        }
        return delivered;
    }

    // synchronized with bowl(), so an over cannot start while a prediction is saved
    public synchronized void predict(long userId, int forInnings, int over, int bucket) {
        if (forInnings != innings || over > 20
                || over != predictions.lastStartedOver(matchNo, innings) + 1) {
            throw new AuthFilter.ApiException(409, "Predictions are open only for the next over");
        }
        if (!predictions.insert(userId, matchNo, innings, over, bucket)) {
            throw new AuthFilter.ApiException(409, "You already predicted this over");
        }
    }

    private Ball bowlInternal(String forcedOutcome) {
        int over = legalBalls / 6 + 1;
        int ballInOver = legalBalls % 6 + 1;
        String batter = BATTERS[striker];
        String bowler = BOWLERS[(over - 1) % BOWLERS.length];

        String extra;
        boolean wicket;
        int offBat;

        if (forcedOutcome == null || forcedOutcome.isEmpty() || "random".equals(forcedOutcome)) {
            int roll = random.nextInt(100);
            extra = roll < 4 ? "wide" : roll < 6 ? "noball" : null;
            wicket = extra == null && roll < 11;
            offBat = (wicket || "wide".equals(extra)) ? 0 : RUNS[random.nextInt(RUNS.length)];
        } else {
            switch (forcedOutcome) {
                case "0", "1", "2", "3", "4", "6" -> {
                    extra = null;
                    wicket = false;
                    offBat = Integer.parseInt(forcedOutcome);
                }
                case "wicket", "w" -> {
                    extra = null;
                    wicket = true;
                    offBat = 0;
                }
                case "wide", "wd" -> {
                    extra = "wide";
                    wicket = false;
                    offBat = 0;
                }
                case "noball", "nb" -> {
                    extra = "noball";
                    wicket = false;
                    offBat = 0;
                }
                default -> throw new AuthFilter.ApiException(
                        400, "Invalid outcome. Use: 0, 1, 2, 3, 4, 6, wicket, wide, noball, or random");
            }
        }

        int ballRuns = offBat + (extra == null ? 0 : 1);
        int nextRuns = runs + ballRuns;
        int nextLegalBalls = extra == null ? legalBalls + 1 : legalBalls;
        int nextStriker = striker;
        int nextNonStriker = nonStriker;
        int nextWickets = wickets;

        if (offBat % 2 == 1) {
            int tmp = nextStriker;
            nextStriker = nextNonStriker;
            nextNonStriker = tmp;
        }
        if (wicket) {
            nextWickets++;
            if (nextWickets < 10) {
                nextStriker = nextWickets + 1;
            }
        }
        if (extra == null && nextLegalBalls % 6 == 0) {
            int tmp = nextStriker;
            nextStriker = nextNonStriker;
            nextNonStriker = tmp;
        }

        long nextSeq = seq + 1;
        double runRate = nextLegalBalls == 0 ? 0.0 : Math.round(nextRuns * 600.0 / nextLegalBalls) / 100.0;
        Ball delivered = new Ball(
                "ball", nextSeq, matchNo, innings, over, ballInOver,
                batter, bowler, ballRuns, extra, wicket,
                nextRuns, nextWickets, nextLegalBalls / 6 + "." + nextLegalBalls % 6, runRate,
                commentator.line(batter, bowler, ballRuns, extra, wicket));

        int nextMatchNo = matchNo;
        int nextInnings = innings;
        int nextTarget = target;
        boolean chased = innings == 2 && nextRuns >= target;
        boolean resetRandom = false;
        if (nextWickets == 10 || nextLegalBalls == 120 || chased) {
            if (innings == 1) {
                nextTarget = nextRuns + 1;
                nextInnings = 2;
            } else {
                nextInnings = 1;
                nextMatchNo = matchNo + 1;
                nextTarget = 0;
                resetRandom = true;
            }
            nextRuns = 0;
            nextWickets = 0;
            nextLegalBalls = 0;
            nextStriker = 0;
            nextNonStriker = 1;
        }

        BallRepository.MatchState nextState = new BallRepository.MatchState(
                nextSeq, nextMatchNo, nextInnings, nextTarget,
                nextRuns, nextWickets, nextLegalBalls, nextStriker, nextNonStriker);

        try {
            repository.saveBallAndState(delivered, nextState);
        } catch (Exception e) {
            log.error("Failed to persist ball seq={}: {}", nextSeq, e.getMessage());
            return null;
        }

        seq = nextSeq;
        matchNo = nextMatchNo;
        innings = nextInnings;
        target = nextTarget;
        runs = nextRuns;
        wickets = nextWickets;
        legalBalls = nextLegalBalls;
        striker = nextStriker;
        nonStriker = nextNonStriker;
        if (resetRandom) {
            random = new Random(42);
        }

        hub.publish(delivered);

        boolean overDone = (delivered.extra() == null && delivered.ball() == 6)
                || innings != delivered.innings();
        if (overDone) {
            try {
                predictions.score(delivered.matchNo(), delivered.innings(), delivered.over());
            } catch (Exception e) {
                log.error("Scoring failed: {}", e.getMessage());
            }
        }
        return delivered;
    }
}
