package com.koushik.krikbuzz;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.ObjectMapper;

@Component
public class MatchHub {
    private static final Logger log = LoggerFactory.getLogger(MatchHub.class);

    private static final int MAX_HISTORY = BallRepository.RETAINED_BALLS;

    private record StoredBall(Ball ball, String json) {
    }

    private record Client(WebSocketSession session, ExecutorService queue) {
    }

    private final Deque<StoredBall> history = new ArrayDeque<>();
    private final Map<String, Client> clients = new HashMap<>();
    private final ObjectMapper mapper;

    public MatchHub(ObjectMapper mapper, BallRepository repository) {
        this.mapper = mapper;
        for (Ball ball : repository.loadRecentBalls(MAX_HISTORY)) {
            history.addLast(new StoredBall(ball, mapper.writeValueAsString(ball)));
        }
    }

    public synchronized void publish(Ball ball) {
        String json = mapper.writeValueAsString(ball);
        history.addLast(new StoredBall(ball, json));
        if (history.size() > MAX_HISTORY) {
            history.removeFirst();
        }
        List<Client> targets = List.copyOf(clients.values());
        long started = System.nanoTime();
        AtomicInteger left = new AtomicInteger(targets.size());
        for (Client client : targets) {
            send(client, json, () -> {
                if (left.decrementAndGet() == 0 && targets.size() >= 20) {
                    log.info("Ball {} sent to {} clients in {} ms", ball.seq(),
                            targets.size(), (System.nanoTime() - started) / 1_000_000);
                }
            });
        }
    }

    public synchronized void broadcast(Object message) {
        String json = mapper.writeValueAsString(message);
        for (Client client : List.copyOf(clients.values())) {
            send(client, json, () -> { });
        }
    }

    // Same lock as publish(): missed balls queue before any live ball arrives.
    public synchronized void join(WebSocketSession session, Long since) {
        if (!session.isOpen()) {
            return;
        }
        Client client = new Client(
                session,
                Executors.newSingleThreadExecutor(Thread.ofVirtual().factory()));
        clients.put(session.getId(), client);
        if (since != null) {
            long minSeq = Math.max(0L, since);
            for (StoredBall sb : history) {
                if (client.queue().isShutdown()) {
                    break;
                }
                if (sb.ball().seq() > minSeq) {
                    send(client, sb.json(), () -> { });
                }
            }
        }
    }

    public synchronized void leave(WebSocketSession session) {
        Client client = clients.remove(session.getId());
        if (client != null) {
            client.queue().shutdownNow();
        }
    }

    public synchronized List<Ball> since(long seq) {
        long minSeq = Math.max(0L, seq);
        return history.stream()
                .map(StoredBall::ball)
                .filter(b -> b.seq() > minSeq)
                .toList();
    }

    private void send(Client client, String json, Runnable done) {
        if (!client.session().isOpen()) {
            leave(client.session());
            done.run();
            return;
        }
        try {
            client.queue().execute(() -> {
                try {
                    if (client.session().isOpen()) {
                        client.session().sendMessage(new TextMessage(json));
                    } else {
                        leave(client.session());
                    }
                } catch (IOException | IllegalStateException e) {
                    leave(client.session());
                } finally {
                    done.run();
                }
            });
        } catch (RejectedExecutionException ignored) {
            done.run();
        }
    }
}
