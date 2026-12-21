package com.koushik.krikbuzz;

public record Ball(String type, long seq, int matchNo, int innings, int over, int ball,
                   String batter, String bowler, int runs, String extra, boolean wicket,
                   int totalRuns, int wickets, String overs, double runRate, String commentary) {
}
