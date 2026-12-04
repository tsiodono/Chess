package client;

import com.google.gson.Gson;
import websocket.commands.UserGameCommand;
import websocket.messages.ServerMessage;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import websocket.messages.ErrorMessage;
import websocket.messages.LoadGameMessage;
import websocket.messages.NotificationMessage;

public final class WebSocketCommunicator {
    private final Gson gson = new Gson();
    private final Consumer<ServerMessage> observer;
    private WebSocket socket;

    public WebSocketCommunicator(Consumer<ServerMessage> observer) {
        this.observer = observer;
    }

    public void connect(String host, int port) {
        String wsScheme = host.startsWith("https://") ? "wss://" : "ws://";
        String cleanHost = host.replaceFirst("^https?://", "");
        String uri = wsScheme + cleanHost + ":" + port + "/ws";

        try {
            socket = HttpClient.newHttpClient()
                    .newWebSocketBuilder()
                    .buildAsync(URI.create(uri), new MessageListener())
                    .get(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("WebSocket connection was interrupted.", ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new IllegalStateException("Could not connect to the game server.", ex);
        }
    }

    public void send(UserGameCommand command) {
        if (socket == null) {
            throw new IllegalStateException("WebSocket is not connected.");
        }

        socket.sendText(gson.toJson(command), true);
    }

    public void close() {
        if (socket != null) {
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "Leaving game");
            socket = null;
        }
    }

    private final class MessageListener implements WebSocket.Listener {
        private final StringBuilder message = new StringBuilder();

        @Override
        public void onOpen(WebSocket webSocket) {
            WebSocket.Listener.super.onOpen(webSocket);
        }

        @Override
        public CompletionStage<?> onText(
                WebSocket webSocket,
                CharSequence data,
                boolean last
        ) {
            message.append(data);

            if (last) {
                ServerMessage serverMessage =
                        parseServerMessage(message.toString());
                message.setLength(0);
                observer.accept(serverMessage);
            }

            webSocket.request(1);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            System.err.println("WebSocket error: " + error.getMessage());
        }
    }

    private ServerMessage parseServerMessage(String json) {
        JsonObject object = gson.fromJson(json, JsonObject.class);
        String type = object.get("serverMessageType").getAsString();

        return switch (ServerMessage.ServerMessageType.valueOf(type)) {
            case LOAD_GAME -> gson.fromJson(json, LoadGameMessage.class);
            case ERROR -> gson.fromJson(json, ErrorMessage.class);
            case NOTIFICATION ->
                    gson.fromJson(json, NotificationMessage.class);
        };
    }
}