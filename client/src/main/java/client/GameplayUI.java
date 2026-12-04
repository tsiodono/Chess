package client;

import chess.ChessGame;
import websocket.commands.UserGameCommand;
import websocket.messages.ErrorMessage;
import websocket.messages.LoadGameMessage;
import websocket.messages.NotificationMessage;
import websocket.messages.ServerMessage;

import java.io.PrintStream;
import java.util.Scanner;

import chess.ChessMove;
import chess.ChessPiece;
import chess.ChessPosition;
import websocket.commands.MakeMoveCommand;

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
                case "move" -> out.println(
                        "Usage: move <start square> <end square> [promotion]");
                case "help" -> showHelp();
                case "redraw" -> redraw();
                case "resign" -> resign();
                case "leave" -> {
                    send(UserGameCommand.CommandType.LEAVE);
                    webSocket.close();
                    playing = false;
                }
                case "" -> { }
                default -> {
                    if (line.startsWith("move ")) {
                        makeMove(line);
                    } else {
                        out.println(
                                "Unknown gameplay command. Type 'help' for commands.");
                    }
                }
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
        out.println("Gameplay commands: help, redraw, move <from> <to> [q|r|b|n], leave");
    }

    private void makeMove(String line) {
        String[] parts = line.split("\\s+");

        if (parts.length < 3 || parts.length > 4) {
            out.println("Usage: move <start square> <end square> [q|r|b|n]");
            return;
        }

        try {
            ChessPosition start = parseSquare(parts[1]);
            ChessPosition end = parseSquare(parts[2]);
            ChessPiece.PieceType promotion =
                    parts.length == 4 ? parsePromotion(parts[3]) : null;

            ChessMove move = new ChessMove(start, end, promotion);

            webSocket.send(new MakeMoveCommand(authToken, gameID, move));
        } catch (IllegalArgumentException ex) {
            out.println(ex.getMessage());
        }
    }

    private void resign() {
        out.print("Are you sure you want to resign? (yes/no): ");

        if (!input.hasNextLine()) {
            return;
        }

        String answer = input.nextLine().trim().toLowerCase();

        if (answer.equals("yes") || answer.equals("y")) {
            send(UserGameCommand.CommandType.RESIGN);
        } else {
            out.println("Resignation cancelled.");
        }
    }

    private ChessPosition parseSquare(String square) {
        if (!square.matches("[a-h][1-8]")) {
            throw new IllegalArgumentException(
                    "Enter squares like e2 or e4.");
        }

        int column = square.charAt(0) - 'a' + 1;
        int row = Character.getNumericValue(square.charAt(1));
        return new ChessPosition(row, column);
    }

    private ChessPiece.PieceType parsePromotion(String value) {
        return switch (value) {
            case "q" -> ChessPiece.PieceType.QUEEN;
            case "r" -> ChessPiece.PieceType.ROOK;
            case "b" -> ChessPiece.PieceType.BISHOP;
            case "n" -> ChessPiece.PieceType.KNIGHT;
            default -> throw new IllegalArgumentException(
                    "Promotion must be q, r, b, or n.");
        };
    }
}