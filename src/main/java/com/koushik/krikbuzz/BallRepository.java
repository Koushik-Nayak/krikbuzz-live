package com.koushik.krikbuzz;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class BallRepository {

    public static final String DEMO_MATCH = "demo";
    public static final int RETAINED_BALLS = 2000;

    public record MatchState(long seq, int matchNo, int innings, int target,
                             int runs, int wickets, int legalBalls,
                             int striker, int nonStriker) {
    }

    private final JdbcTemplate jdbc;

    public BallRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void saveBallAndState(Ball ball, MatchState state) {
        jdbc.update(
                """
                INSERT INTO balls (
                    seq, match_id, match_no, innings, over_no, ball_no,
                    batter, bowler, runs, extra, wicket,
                    total_runs, wickets, overs, run_rate, commentary
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (seq) DO NOTHING
                """,
                ball.seq(), DEMO_MATCH, ball.matchNo(), ball.innings(), ball.over(), ball.ball(),
                ball.batter(), ball.bowler(), ball.runs(), ball.extra(), ball.wicket(),
                ball.totalRuns(), ball.wickets(), ball.overs(), ball.runRate(), ball.commentary());

        jdbc.update(
                """
                INSERT INTO match_state (
                    match_id, seq, match_no, innings, target,
                    runs, wickets, legal_balls, striker, non_striker, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW())
                ON CONFLICT (match_id) DO UPDATE SET
                    seq = EXCLUDED.seq,
                    match_no = EXCLUDED.match_no,
                    innings = EXCLUDED.innings,
                    target = EXCLUDED.target,
                    runs = EXCLUDED.runs,
                    wickets = EXCLUDED.wickets,
                    legal_balls = EXCLUDED.legal_balls,
                    striker = EXCLUDED.striker,
                    non_striker = EXCLUDED.non_striker,
                    updated_at = NOW()
                """,
                DEMO_MATCH, state.seq(), state.matchNo(), state.innings(), state.target(),
                state.runs(), state.wickets(), state.legalBalls(), state.striker(), state.nonStriker());

        if (ball.seq() % 200 == 0 && ball.seq() > RETAINED_BALLS) {
            jdbc.update(
                    "DELETE FROM balls WHERE match_id = ? AND seq <= ?",
                    DEMO_MATCH, ball.seq() - RETAINED_BALLS);
        }
    }

    public List<Ball> loadRecentBalls(int limit) {
        return jdbc.query(
                """
                SELECT seq, match_no, innings, over_no, ball_no, batter, bowler,
                       runs, extra, wicket, total_runs, wickets, overs, run_rate, commentary
                FROM (
                    SELECT seq, match_no, innings, over_no, ball_no, batter, bowler,
                           runs, extra, wicket, total_runs, wickets, overs, run_rate, commentary
                    FROM balls
                    WHERE match_id = ?
                    ORDER BY seq DESC
                    LIMIT ?
                ) recent
                ORDER BY seq ASC
                """,
                this::mapBall,
                DEMO_MATCH, limit);
    }

    public Optional<MatchState> loadState() {
        List<MatchState> rows = jdbc.query(
                """
                SELECT seq, match_no, innings, target, runs, wickets,
                       legal_balls, striker, non_striker
                FROM match_state
                WHERE match_id = ?
                """,
                (rs, rowNum) -> new MatchState(
                        rs.getLong("seq"),
                        rs.getInt("match_no"),
                        rs.getInt("innings"),
                        rs.getInt("target"),
                        rs.getInt("runs"),
                        rs.getInt("wickets"),
                        rs.getInt("legal_balls"),
                        rs.getInt("striker"),
                        rs.getInt("non_striker")),
                DEMO_MATCH);
        return rows.stream().findFirst();
    }

    private Ball mapBall(ResultSet rs, int rowNum) throws SQLException {
        return new Ball(
                "ball",
                rs.getLong("seq"),
                rs.getInt("match_no"),
                rs.getInt("innings"),
                rs.getInt("over_no"),
                rs.getInt("ball_no"),
                rs.getString("batter"),
                rs.getString("bowler"),
                rs.getInt("runs"),
                rs.getString("extra"),
                rs.getBoolean("wicket"),
                rs.getInt("total_runs"),
                rs.getInt("wickets"),
                rs.getString("overs"),
                rs.getDouble("run_rate"),
                rs.getString("commentary"));
    }
}
