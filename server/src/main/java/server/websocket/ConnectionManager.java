package server.websocket;

import com.google.gson.Gson;
import org.eclipse.jetty.websocket.api.Session;
import websocket.messages.ServerMessage;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class ConnectionManager {
    private final Gson gson = new Gson();
    private final Map<Session, Connection> connections =
            new ConcurrentHashMap<>();

    public record Connection(int gameID, String username) { }

    public void add(Session session, int gameID, String username) {
        connections.put(session, new Connection(gameID, username));
    }


    public Connection get(Session session) {
        return connections.get(session);
    }

    public void remove(Session session) {
        connections.remove(session);
    }

    public void send(Session session, ServerMessage message)
            throws IOException {
        sendJson(session, gson.toJson(message));
    }


    public void broadcast(int gameID, ServerMessage message,
                          Session excludedSession) {
        String json = gson.toJson(message);

        for (var entry : connections.entrySet()) {
            Session session = entry.getKey();
            Connection connection = entry.getValue();

            if (connection.gameID() != gameID
                    || session.equals(excludedSession)) {
                continue;
            }

            try {
                sendJson(session, json);
            } catch (IOException | IllegalStateException ex) {
                // A disconnected client must not prevent delivery
                // to the remaining participants.
                remove(session);
            }
        }
    }

    private void sendJson(Session session, String json)
            throws IOException {
        // Prevent simultaneous writes to the same connection.
        synchronized (session) {
            if (!session.isOpen()) {
                throw new IOException("WebSocket connection is closed.");
            }

            session.getRemote().sendString(json);
        }
    }
}