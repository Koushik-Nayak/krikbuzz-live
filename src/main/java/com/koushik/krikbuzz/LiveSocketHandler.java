package com.koushik.krikbuzz;

import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;

@Component
public class LiveSocketHandler extends TextWebSocketHandler {

    private final MatchHub hub;

    public LiveSocketHandler(MatchHub hub) {
        this.hub = hub;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        if (session.getUri() == null) {
            session.close(CloseStatus.BAD_DATA);
            return;
        }
        var params = UriComponentsBuilder.fromUri(session.getUri()).build().getQueryParams();
        if (!"demo".equals(params.getFirst("matchId"))) {
            session.close(CloseStatus.BAD_DATA);
            return;
        }
        String sinceParam = params.getFirst("since");
        Long since = (sinceParam != null && sinceParam.matches("\\d{1,18}"))
                ? Long.parseLong(sinceParam)
                : null;
        hub.join(session, since);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        hub.leave(session);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        hub.leave(session);
    }
}
