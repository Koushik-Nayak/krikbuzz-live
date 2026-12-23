package com.koushik.krikbuzz;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(
        controllers = {
            HealthController.class,
            MatchController.class,
            AuthController.class,
            PredictionController.class
        },
        properties = "app.jwt.secret=test-secret-key-that-is-at-least-32-chars")
@Import(JwtService.class)
class ApiContractTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JwtService jwt;

    @MockitoBean
    private MatchHub hub;

    @MockitoBean
    private Simulator simulator;

    @MockitoBean
    private PredictionRepository predictions;

    @MockitoBean
    private UserRepository users;

    @Test
    void healthAndMatchesContracts() throws Exception {
        mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));

        mvc.perform(get("/api/matches"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("demo"))
                .andExpect(jsonPath("$[0].status").value("live"));

        when(hub.since(5L)).thenReturn(List.of());
        mvc.perform(get("/api/matches/demo/balls?since=5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balls").isArray());
        verify(hub).since(5L);

        mvc.perform(get("/api/matches/unknown/balls"))
                .andExpect(status().isNotFound());
    }

    @Test
    void authValidationAndMeContract() throws Exception {
        mvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"bad-email\",\"password\":\"123456\",\"name\":\"Fan\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());

        mvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"fan@krikbuzz.demo\",\"password\":\"123\",\"name\":\"Fan\"}"))
                .andExpect(status().isBadRequest());

        when(users.existsByEmail("fan@krikbuzz.demo")).thenReturn(true);
        mvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"fan@krikbuzz.demo\",\"password\":\"FanDemo123!\",\"name\":\"Fan\"}"))
                .andExpect(status().isConflict());

        when(users.findByEmail("missing@krikbuzz.demo")).thenReturn(Optional.empty());
        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"missing@krikbuzz.demo\",\"password\":\"secret123\"}"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized());

        String fanToken = jwt.sign(new UserRepository.PublicUser(
                1L, "Demo Fan", "fan@krikbuzz.demo", "fan"));
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + fanToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value("fan@krikbuzz.demo"))
                .andExpect(jsonPath("$.user.role").value("fan"));
    }

    @Test
    void authHappyPathSignupAndLogin() throws Exception {
        when(users.existsByEmail("newfan@krikbuzz.demo")).thenReturn(false);
        when(users.create(eq("New Fan"), eq("newfan@krikbuzz.demo"), anyString(), eq("fan")))
                .thenReturn(new UserRepository.UserRow(9L, "New Fan", "newfan@krikbuzz.demo", "hashed", "fan"));

        mvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"newfan@krikbuzz.demo\",\"password\":\"FanDemo123!\",\"name\":\"New Fan\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.user.id").value(9))
                .andExpect(jsonPath("$.user.name").value("New Fan"))
                .andExpect(jsonPath("$.user.email").value("newfan@krikbuzz.demo"))
                .andExpect(jsonPath("$.user.role").value("fan"));

        String hash = new BCryptPasswordEncoder().encode("FanDemo123!");
        when(users.findByEmail("fan@krikbuzz.demo"))
                .thenReturn(Optional.of(new UserRepository.UserRow(1L, "Demo Fan", "fan@krikbuzz.demo", hash, "fan")));

        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"fan@krikbuzz.demo\",\"password\":\"FanDemo123!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.user.name").value("Demo Fan"))
                .andExpect(jsonPath("$.user.email").value("fan@krikbuzz.demo"))
                .andExpect(jsonPath("$.user.role").value("fan"));

        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"fan@krikbuzz.demo\",\"password\":\"WrongPass!\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void simulateRequiresAdminRole() throws Exception {
        String fanToken = jwt.sign(new UserRepository.PublicUser(
                1L, "Demo Fan", "fan@krikbuzz.demo", "fan"));
        String adminToken = jwt.sign(new UserRepository.PublicUser(
                2L, "Demo Admin", "admin@krikbuzz.demo", "admin"));

        mvc.perform(post("/api/matches/demo/simulate"))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/matches/demo/simulate")
                        .header("Authorization", "Bearer " + fanToken))
                .andExpect(status().isForbidden());

        Ball ball = new Ball("ball", 10L, 1, 1, 2, 1, "Rahul", "Anil", 4, null, false,
                14, 0, "1.1", 12.0, "Rahul hits Anil for FOUR!");
        when(simulator.simulateNext("4")).thenReturn(ball);

        mvc.perform(post("/api/matches/demo/simulate")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"4\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.simulatedBy").value("Demo Admin"))
                .andExpect(jsonPath("$.ball.seq").value(10));
    }

    @Test
    void predictionValidationAndLeaderboardContracts() throws Exception {
        String fanToken = jwt.sign(new UserRepository.PublicUser(
                1L, "Demo Fan", "fan@krikbuzz.demo", "fan"));

        mvc.perform(post("/api/matches/demo/predictions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"innings\":1,\"over\":2,\"bucket\":\"6-10\"}"))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/matches/demo/predictions")
                        .header("Authorization", "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"innings\":1,\"over\":0,\"bucket\":\"6-10\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/matches/demo/predictions")
                        .header("Authorization", "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"innings\":1,\"over\":21,\"bucket\":\"6-10\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/matches/demo/predictions")
                        .header("Authorization", "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"innings\":1,\"over\":2,\"bucket\":\"20+\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/matches/demo/predictions")
                        .header("Authorization", "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"innings\":1,\"over\":2,\"bucket\":\"6-10\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.bucket").value("6-10"));
        verify(simulator).predict(1L, 1, 2, 1);

        when(predictions.leaderboard()).thenReturn(List.of(Map.of("name", "Demo Fan", "points", 10)));
        mvc.perform(get("/api/matches/demo/leaderboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.leaderboard[0].name").value("Demo Fan"));
    }

}
