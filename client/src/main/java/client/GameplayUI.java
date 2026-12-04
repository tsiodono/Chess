package client;

import chess.ChessGame;
import websocket.commands.UserGameCommand;
import websocket.messages.ErrorMessage;
import websocket.messages.LoadGameMessage;
import websocket.messages.NotificationMessage;
import websocket.messages.ServerMessage;

import java.io.PrintStream;
import java.util.Scanner;

public final class GameplayUI {
    private final int port;
    private final String authToken;
    private final int gameID;
    private final ChessGame.TeamColor perspective;
    private final Scanner input;
    private final PrintStream out;

    private final WebSocketCommunicator webSocket;
    private volatile ChessGame currentGame;

    public GameplayUI(
            int port,
            String authToken,
            int gameID,
            ChessGame.TeamColor perspective,
            Scanner input,
            PrintStream out
    ) {
        this.port = port;
        this.authToken = authToken;
        this.gameID = gameID;
        this.perspective = perspective;
        this.input = input;
        this.out = out;
        this.webSocket = new WebSocketCommunicator(this::handleMessage);
    }

    public void run() {
        webSocket.connect("localhost", port);
        send(UserGameCommand.CommandType.CONNECT);

        boolean playing = true;
        while (playing && input.hasNextLine()) {
            out.print("[game] > ");
            String line = input.nextLine().trim().toLowerCase();

            switch (line) {
                case "help" -> showHelp();
                case "redraw" -> redraw();
                case "leave" -> {
                    send(UserGameCommand.CommandType.LEAVE);
                    webSocket.close();
                    playing = false;
                }
                case "" -> { }
                default -> out.println(
                        "Unknown gameplay command. Type 'help' for commands.");
            }
        }
    }

    private void handleMessage(ServerMessage message) {
        if (message instanceof LoadGameMessage loadMessage) {
            currentGame = loadMessage.getGame();
            redraw();
        } else if (message instanceof ErrorMessage errorMessage) {
            out.println(errorMessage.getErrorMessage());
        } else if (message instanceof NotificationMessage notification) {
            out.println(notification.getMessage());
        }
    }

    private void send(UserGameCommand.CommandType type) {
        webSocket.send(new UserGameCommand(type, authToken, gameID));
    }

    private void redraw() {
        ChessGame game = currentGame;
        if (game == null) {
            out.println("Waiting for the server to send the game board.");
            return;
        }

        BoardPrinter.drawBoard(game, perspective, out);
    }

    private void showHelp() {
        out.println("Gameplay commands: help, redraw, leave");
    }
}