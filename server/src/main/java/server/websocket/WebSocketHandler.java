package server.websocket;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import dataaccess.AuthDAO;
import dataaccess.DataAccessException;
import dataaccess.GameDAO;
import model.AuthData;
import model.GameData;
import org.eclipse.jetty.websocket.api.Session;
import websocket.commands.UserGameCommand;
import websocket.messages.ErrorMessage;
import websocket.messages.LoadGameMessage;
import websocket.messages.NotificationMessage;

import java.io.IOException;

import chess.ChessGame;
import chess.ChessMove;
import chess.ChessPiece;
import chess.ChessPosition;
import chess.InvalidMoveException;
import model.GameData;
import websocket.commands.MakeMoveCommand;

public final class WebSocketHandler {
    private final Gson gson = new Gson();
    private final AuthDAO auths;
    private final GameDAO games;
    private final ConnectionManager connections = new ConnectionManager();

    public WebSocketHandler(AuthDAO auths, GameDAO games) {
        this.auths = auths;
        this.games = games;
    }

    public synchronized void onMessage(Session session, String json) {
        try {
            UserGameCommand command =
                    gson.fromJson(json, UserGameCommand.class);

            validateCommand(command);

            switch (command.getCommandType()) {
                case CONNECT -> connect(session, command);
                case MAKE_MOVE -> makeMove(session, json, command);
                case LEAVE -> leave(session,command);
                case RESIGN -> resign(session,command);
                default -> sendError(session,
                        "This gameplay command is not implemented yet.");
            }
        } catch (JsonParseException ex) {
            sendError(session, "Invalid command JSON.");
        } catch (IllegalArgumentException ex) {
            sendError(session, ex.getMessage());
        } catch (DataAccessException ex) {
            sendError(session, "Unable to access game data.");
        } catch (IOException ex) {
            connections.remove(session);
        }
    }

    private void makeMove(Session session, String json, UserGameCommand command)
            throws DataAccessException, IOException {
        // The client must have successfully connected to this game.
        ConnectionManager.Connection connection = connections.get(session);
        if (connection == null
                || connection.gameID() != command.getGameID()) {
            sendError(session, "You are not connected to this game.");
            return;
        }

        // Recheck the token so a stale or invalid session cannot move.
        AuthData auth = auths.find(command.getAuthToken())
                .orElseThrow(() ->
                        new IllegalArgumentException("Invalid authentication token."));

        if (!auth.username().equals(connection.username())) {
            sendError(session, "This connection belongs to another user.");
            return;
        }

        // Observers are connected but do not have a player seat.
        GameData storedGame = games.find(command.getGameID())
                .orElseThrow(() ->
                        new IllegalArgumentException("Game does not exist."));

        ChessGame.TeamColor playerColor;
        if (auth.username().equals(storedGame.whiteUsername())) {
            playerColor = ChessGame.TeamColor.WHITE;
        } else if (auth.username().equals(storedGame.blackUsername())) {
            playerColor = ChessGame.TeamColor.BLACK;
        } else {
            sendError(session, "Observers cannot make moves.");
            return;
        }

        ChessGame game = storedGame.game();
        if (game.isGameOver()) {
            sendError(session, "The game is over; moves are not allowed.");
            return;
        }

        if (game.getTeamTurn() != playerColor) {
            sendError(session, "It is not your turn.");
            return;
        }

        MakeMoveCommand moveCommand =
                gson.fromJson(json, MakeMoveCommand.class);
        ChessMove move = moveCommand.getMove();

        if (move == null
                || move.getStartPosition() == null
                || move.getEndPosition() == null) {
            sendError(session, "The move is missing a start or end position.");
            return;
        }

        ChessPiece movingPiece =
                game.getBoard().getPiece(move.getStartPosition());

        if (movingPiece == null || movingPiece.getTeamColor() != playerColor) {
            sendError(session, "You can only move your own piece.");
            return;
        }

        try {
            game.makeMove(move);
        } catch (InvalidMoveException ex) {
            sendError(session, "That move is illegal.");
            return;
        }

        ChessGame.TeamColor nextTurn = game.getTeamTurn();
        String moveDescription = describeMove(move, movingPiece);

        if (game.isInCheckmate(nextTurn) || game.isInStalemate(nextTurn)) {
            game.endGame();
        }

        GameData updatedGame = new GameData(
                storedGame.gameID(),
                storedGame.whiteUsername(),
                storedGame.blackUsername(),
                storedGame.gameName(),
                game
        );
        games.update(updatedGame);

        // All participants, including the mover, need the updated board.
        connections.broadcast(
                updatedGame.gameID(),
                new LoadGameMessage(game),
                null
        );

        // The move notification goes to everyone except the mover.
        connections.broadcast(
                updatedGame.gameID(),
                new NotificationMessage(
                        auth.username() + " moved " + moveDescription + "."
                ),
                session
        );

        // Check, checkmate, and stalemate notices go to every participant.
        if (game.isInCheckmate(nextTurn)) {
            connections.broadcast(
                    updatedGame.gameID(),
                    new NotificationMessage(
                            usernameForColor(updatedGame, nextTurn) + " is in checkmate."
                    ),
                    null
            );
        } else if (game.isInCheck(nextTurn)) {
            connections.broadcast(
                    updatedGame.gameID(),
                    new NotificationMessage(
                            usernameForColor(updatedGame, nextTurn) + " is in check."
                    ),
                    null
            );
        } else if (game.isInStalemate(nextTurn)) {
            connections.broadcast(
                    updatedGame.gameID(),
                    new NotificationMessage("The game ended in stalemate."),
                    null
            );
        }
    }

    private void leave(Session session, UserGameCommand command)
            throws DataAccessException, IOException {
        ConnectionManager.Connection connection = connections.get(session);

        if (connection == null
                || connection.gameID() != command.getGameID()) {
            sendError(session, "You are not connected to this game.");
            return;
        }

        AuthData auth = auths.find(command.getAuthToken())
                .orElseThrow(() ->
                        new IllegalArgumentException("Invalid authentication token."));

        if (!auth.username().equals(connection.username())) {
            sendError(session, "This connection belongs to another user.");
            return;
        }

        GameData game = games.find(command.getGameID())
                .orElseThrow(() ->
                        new IllegalArgumentException("Game does not exist."));

        boolean wasWhite = auth.username().equals(game.whiteUsername());
        boolean wasBlack = auth.username().equals(game.blackUsername());

        if (wasWhite || wasBlack) {
            GameData updatedGame = new GameData(
                    game.gameID(),
                    wasWhite ? null : game.whiteUsername(),
                    wasBlack ? null : game.blackUsername(),
                    game.gameName(),
                    game.game()
            );
            games.update(updatedGame);
        }

        // Remove them before broadcasting so they no longer receive the notice.
        connections.remove(session);

        connections.broadcast(
                game.gameID(),
                new NotificationMessage(auth.username() + " left the game."),
                null
        );
    }

    private void resign(Session session, UserGameCommand command)
            throws DataAccessException, IOException {
        ConnectionManager.Connection connection = connections.get(session);

        if (connection == null
                || connection.gameID() != command.getGameID()) {
            sendError(session, "You are not connected to this game.");
            return;
        }

        AuthData auth = auths.find(command.getAuthToken())
                .orElseThrow(() ->
                        new IllegalArgumentException("Invalid authentication token."));

        if (!auth.username().equals(connection.username())) {
            sendError(session, "This connection belongs to another user.");
            return;
        }

        GameData game = games.find(command.getGameID())
                .orElseThrow(() ->
                        new IllegalArgumentException("Game does not exist."));

        boolean isPlayer = auth.username().equals(game.whiteUsername())
                || auth.username().equals(game.blackUsername());

        if (!isPlayer) {
            sendError(session, "Observers cannot resign.");
            return;
        }

        if (game.game().isGameOver()) {
            sendError(session, "The game is already over.");
            return;
        }

        game.game().endGame();
        games.update(game);

        // Include the resigning player and any observers.
        connections.broadcast(
                game.gameID(),
                new NotificationMessage(auth.username() + " resigned."),
                null
        );
    }

    private String usernameForColor(
            GameData game,
            ChessGame.TeamColor color
    ) {
        return color == ChessGame.TeamColor.WHITE
                ? game.whiteUsername()
                : game.blackUsername();
    }

    private String describeMove(ChessMove move, ChessPiece piece) {
        return piece.getPieceType().name().toLowerCase()
                + " from " + describeSquare(move.getStartPosition())
                + " to " + describeSquare(move.getEndPosition());
    }

    private String describeSquare(ChessPosition position) {
        char file = (char) ('a' + position.getColumn() - 1);
        return file + Integer.toString(position.getRow());
    }

    public synchronized void onClose(Session session) {
        connections.remove(session);
    }

    private void validateCommand(UserGameCommand command) {
        if (command == null || command.getCommandType() == null) {
            throw new IllegalArgumentException("A command type is required.");
        }

        if (command.getAuthToken() == null
                || command.getAuthToken().isBlank()) {
            throw new IllegalArgumentException(
                    "An authentication token is required.");
        }

        if (command.getGameID() == null || command.getGameID() <= 0) {
            throw new IllegalArgumentException("A valid game ID is required.");
        }
    }

    private void connect(Session session, UserGameCommand command)
            throws DataAccessException, IOException {
        AuthData auth = auths.find(command.getAuthToken())
                .orElseThrow(() ->
                        new IllegalArgumentException("Invalid authentication token."));

        GameData game = games.find(command.getGameID())
                .orElseThrow(() ->
                        new IllegalArgumentException("Game does not exist."));

        ConnectionManager.Connection existing = connections.get(session);

        if (existing != null) {
            if (existing.gameID() != game.gameID()
                    || !existing.username().equals(auth.username())) {
                throw new IllegalArgumentException(
                        "Leave the current game before connecting to another.");
            }

            connections.send(session, new LoadGameMessage(game.game()));
            return;
        }

        connections.add(session, game.gameID(), auth.username());
        connections.send(session, new LoadGameMessage(game.game()));

        String message = connectionMessage(auth.username(), game);
        connections.broadcast(game.gameID(),
                new NotificationMessage(message), session);
    }

    private String connectionMessage(String username, GameData game) {
        if (username.equals(game.whiteUsername())) {
            return username + " joined as the White player.";
        }

        if (username.equals(game.blackUsername())) {
            return username + " joined as the Black player.";
        }

        return username + " joined as an observer.";
    }

    private void sendError(Session session, String reason) {
        try {
            connections.send(session, new ErrorMessage(reason));
        } catch (IOException | IllegalStateException ex) {
            connections.remove(session);
        }
    }
}