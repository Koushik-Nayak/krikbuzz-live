package com.koushik.krikbuzz;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PredictionRepository {

    private final JdbcTemplate jdbc;

    public PredictionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int lastStartedOver(int matchNo, int innings) {
        return jdbc.queryForObject(
                "SELECT COALESCE(MAX(over_no),0) FROM balls WHERE match_no=? AND innings=?",
                Integer.class, matchNo, innings);
    }

    public boolean insert(long userId, int matchNo, int innings, int over, int bucket) {
        return jdbc.update("INSERT INTO predictions (user_id,match_no,innings,over_no,bucket) "
                + "VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING",
                userId, matchNo, innings, over, bucket) == 1;
    }

    public void score(int matchNo, int innings, int over) {
        int runs = jdbc.queryForObject(
                "SELECT COALESCE(SUM(runs),0) FROM balls WHERE match_no=? AND innings=? AND over_no=?",
                Integer.class, matchNo, innings, over);
        int actual = runs <= 5 ? 0 : runs <= 10 ? 1 : 2;
        jdbc.update("UPDATE predictions SET points = CASE WHEN bucket=? THEN 10 "
                + "WHEN ABS(bucket-?)=1 THEN 3 ELSE 0 END "
                + "WHERE match_no=? AND innings=? AND over_no=? AND points IS NULL",
                actual, actual, matchNo, innings, over);
    }

    public List<Map<String, Object>> leaderboard() {
        return jdbc.queryForList("SELECT u.username AS name, SUM(p.points) AS points "
                + "FROM predictions p JOIN users u ON u.id=p.user_id "
                + "WHERE p.points IS NOT NULL GROUP BY u.id, u.username "
                + "ORDER BY points DESC, u.username LIMIT 50");
    }
}
