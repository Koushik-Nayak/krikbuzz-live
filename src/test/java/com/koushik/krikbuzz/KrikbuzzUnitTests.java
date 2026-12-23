package com.koushik.krikbuzz;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class KrikbuzzUnitTests {

    private final ObjectMapper mapper = new ObjectMapper();

    @ParameterizedTest
    @CsvSource({"0,0", "5,0", "6,1", "10,1", "11,2", "18,2"})
    void predictionScoreMapsRunsToBucket(int runs, int expectedBucket) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(1), eq(1), eq(3)))
                .thenReturn(runs);

        new PredictionRepository(jdbc).score(1, 1, 3);

        verify(jdbc).update(anyString(), eq(expectedBucket), eq(expectedBucket), eq(1), eq(1), eq(3));
    }

    @Test
    void simulatorComputesOversRunRateAndScoresCompletedOver() {
        MatchHub hub = mock(MatchHub.class);
        BallRepository repo = mock(BallRepository.class);
        PredictionRepository preds = mock(PredictionRepository.class);
        Commentator commentator = mock(Commentator.class);
        when(repo.loadState()).thenReturn(Optional.empty());
        when(commentator.line(anyString(), anyString(), anyInt(), any(), anyBoolean())).thenReturn("line");

        Simulator sim = new Simulator(hub, repo, preds, commentator);

        Ball wide = sim.simulateNext("wide");
        assertEquals("wide", wide.extra());
        assertEquals(1, wide.totalRuns());
        assertEquals("0.0", wide.overs());
        assertEquals(0.0, wide.runRate());

        Ball four = sim.simulateNext("4");
        assertEquals(5, four.totalRuns());
        assertEquals("0.1", four.overs());
        assertEquals(30.0, four.runRate());

        sim.simulateNext("1");
        sim.simulateNext("0");
        sim.simulateNext("2");
        sim.simulateNext("0");
        Ball sixth = sim.simulateNext("1");

        assertEquals(9, sixth.totalRuns());
        assertEquals("1.0", sixth.overs());
        assertEquals(9.0, sixth.runRate());
        verify(preds).score(1, 1, 1);
    }

    @Test
    void simulatorRejectsInvalidOutcomeAndOutOfWindowPredictions() {
        MatchHub hub = mock(MatchHub.class);
        BallRepository repo = mock(BallRepository.class);
        PredictionRepository preds = mock(PredictionRepository.class);
        Commentator commentator = mock(Commentator.class);
        when(repo.loadState()).thenReturn(Optional.empty());
        when(preds.lastStartedOver(1, 1)).thenReturn(1);
        when(preds.insert(10L, 1, 1, 2, 1)).thenReturn(true, false);

        Simulator sim = new Simulator(hub, repo, preds, commentator);

        AuthFilter.ApiException badOutcome = assertThrows(
                AuthFilter.ApiException.class, () -> sim.simulateNext("5"));
        assertEquals(400, badOutcome.status());

        assertThrows(AuthFilter.ApiException.class, () -> sim.predict(10L, 2, 2, 1));
        assertThrows(AuthFilter.ApiException.class, () -> sim.predict(10L, 1, 3, 1));
        assertThrows(AuthFilter.ApiException.class, () -> sim.predict(10L, 1, 21, 1));

        sim.predict(10L, 1, 2, 1);
        AuthFilter.ApiException duplicate = assertThrows(
                AuthFilter.ApiException.class, () -> sim.predict(10L, 1, 2, 1));
        assertEquals(409, duplicate.status());
    }

    @Test
    void commentatorValidatorAcceptsGroundedAndRejectsBadLines() {
        assertTrue(Commentator.valid("Farhan to Aditya, no run.",
                "Farhan keeps it tight and Aditya cannot get it away."));
        assertTrue(Commentator.valid("Anil to Rahul, FOUR.",
                "Rahul sends Anil's delivery racing away for FOUR!"));

        assertFalse(Commentator.valid("Suresh to Aditya, OUT!",
                "Suresh to Aditya, OUT!"));
        assertFalse(Commentator.valid("Suresh to Aditya, OUT!",
                "Aditya is bowled by Suresh!"));
        assertFalse(Commentator.valid("Joseph to Nikhil, FOUR.",
                "Joseph sends Nikhil's delivery racing away for FOUR!"));
        assertFalse(Commentator.valid("Farhan to Arjun, no run.",
                "Arjun keeps Farhan's ball tight with no run."));
        assertFalse(Commentator.valid("Harpreet to Nikhil, one run.",
                "Harpreet keeps it tight and Nikhil cannot get it away."));
        assertFalse(Commentator.valid("Harpreet to Karan, one run.",
                "Karan gets a boundary off Harpreet."));
        assertFalse(Commentator.valid("Anil to Rahul, FOUR.",
                "Rahul clears the rope off Anil for a massive SIX!"));
        assertFalse(Commentator.valid("Anil to Rahul, SIX.",
                "Rahul sends Anil's delivery away for FOUR!"));
        assertFalse(Commentator.valid("Harpreet to Rahul, wide ball.",
                "Harpreet slips one past Rahul."));
        assertFalse(Commentator.valid("Farhan to Sameer, no-ball, one run.",
                "Sameer takes a quick single off Farhan."));
    }

    @Test
    void commentatorParseLinesHandlesWrappedAndMalformedJson() {
        assertEquals(List.of("a", "b"),
                Commentator.parseLines(mapper, "```json\n{\"lines\":[\"a\",\"b\"]}\n```", 2));
        assertTrue(Commentator.parseLines(mapper, "{\"lines\":[\"a\"]", 1).isEmpty());
        assertTrue(Commentator.parseLines(mapper, "{\"lines\":[\"a\"]}", 2).isEmpty());
        assertTrue(Commentator.parseLines(mapper, "{\"other\":[]}", 0).isEmpty());
    }

    @Test
    void askGuardrailAndShortcutChecks() {
        assertTrue(AskController.isSimpleTopScorer("Who is the top scorer?"));
        assertFalse(AskController.isSimpleTopScorer("Who is the top scorer in innings 2?"));
        assertFalse(AskController.isSimpleTopScorer("Who is the top scorer excluding Rahul?"));
        assertFalse(AskController.isSimpleTopScorer("Who is the top scorer with most sixes?"));

        assertTrue(AskController.isGrounded(
                "{\"runs\":10.0,\"wickets\":2}", "Top score is 10 with 2 wickets."));
        assertFalse(AskController.isGrounded(
                "{\"runs\":10,\"wickets\":2}", "Top score is 25 with 2 wickets."));
        assertEquals(
                Set.of(new BigDecimal("10").stripTrailingZeros(), new BigDecimal("2.5")),
                AskController.numbers("10.0 and 2.50"));
    }

    @Test
    void jwtServiceSignsVerifiesAndRejectsInvalidTokens() {
        assertThrows(IllegalStateException.class, () -> new JwtService("too-short", 72, mapper));

        JwtService jwt = new JwtService("0123456789abcdef0123456789abcdef", 72, mapper);
        UserRepository.PublicUser user = new UserRepository.PublicUser(
                7L, "Demo Fan", "fan@krikbuzz.demo", "fan");

        String token = jwt.sign(user);
        assertEquals(Optional.of(user), jwt.verify(token));
        assertTrue(jwt.verify(token + "x").isEmpty());
        assertTrue(jwt.verify("not-a-jwt").isEmpty());

        JwtService other = new JwtService("fedcba9876543210fedcba9876543210", 72, mapper);
        assertTrue(other.verify(token).isEmpty());

        JwtService expired = new JwtService("0123456789abcdef0123456789abcdef", -1, mapper);
        assertTrue(expired.verify(expired.sign(user)).isEmpty());
    }
}