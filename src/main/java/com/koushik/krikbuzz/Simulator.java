package com.koushik.krikbuzz;

import java.util.Random;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class Simulator {

    private static final String[] BATTERS = {
        "Arjun", "Rahul", "Vikram", "Sameer", "Nikhil",
        "Karan", "Aditya", "Manish", "Ravi", "Imran", "Deepak"
    };
    private static final String[] BOWLERS = {"Suresh", "Anil", "Farhan", "Joseph", "Harpreet"};
    private static final int[] RUNS = {0, 0, 0, 1, 1, 1, 1, 2, 2, 3, 4, 4, 6};

    private final MatchHub hub;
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

    public Simulator(MatchHub hub) {
        this.hub = hub;
    }

    @Scheduled(fixedRate = 2500)
    public void bowl() {
        int over = legalBalls / 6 + 1;
        int ballInOver = legalBalls % 6 + 1;
        String batter = BATTERS[striker];
        String bowler = BOWLERS[(over - 1) % BOWLERS.length];

        int roll = random.nextInt(100);
        String extra = roll < 4 ? "wide" : roll < 6 ? "noball" : null;
        boolean wicket = extra == null && roll < 11;
        int offBat = (wicket || "wide".equals(extra)) ? 0 : RUNS[random.nextInt(RUNS.length)];
        int ballRuns = offBat + (extra == null ? 0 : 1);

        runs += ballRuns;
        if (extra == null) {
            legalBalls++;
        }
        if (offBat % 2 == 1) {
            swapStrike();
        }
        if (wicket) {
            wickets++;
            if (wickets < 10) {
                striker = wickets + 1;
            }
        }
        if (extra == null && legalBalls % 6 == 0) {
            swapStrike();
        }

        double runRate = legalBalls == 0 ? 0.0 : Math.round(runs * 600.0 / legalBalls) / 100.0;
        hub.publish(new Ball(
                "ball", ++seq, matchNo, innings, over, ballInOver,
                batter, bowler, ballRuns, extra, wicket,
                runs, wickets, legalBalls / 6 + "." + legalBalls % 6, runRate));

        boolean chased = innings == 2 && runs >= target;
        if (wickets == 10 || legalBalls == 120 || chased) {
            nextInnings();
        }
    }

    private void swapStrike() {
        int temp = striker;
        striker = nonStriker;
        nonStriker = temp;
    }

    private void nextInnings() {
        if (innings == 1) {
            target = runs + 1;
            innings = 2;
        } else {
            innings = 1;
            matchNo++;
            random = new Random(42);
        }
        runs = 0;
        wickets = 0;
        legalBalls = 0;
        striker = 0;
        nonStriker = 1;
    }
}
