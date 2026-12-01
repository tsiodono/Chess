package websocket.messages;

public class ErrorMessage extends ServerMessage {
    private final String errorMessage;

    public ErrorMessage(String reason) {
        super(ServerMessageType.ERROR);
        this.errorMessage = "Error: " + reason;
    }

    public String getErrorMessage() {
        return errorMessage;
    }
}