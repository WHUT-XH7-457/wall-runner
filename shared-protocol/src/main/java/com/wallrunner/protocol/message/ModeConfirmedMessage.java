package com.wallrunner.protocol.message;

import com.wallrunner.protocol.MessageType;
import com.wallrunner.protocol.ProtocolMessage;

public record ModeConfirmedMessage(
        String mode, String roomId, String playerId, String fillColor, String strokeColor, String resumeToken)
        implements ProtocolMessage {
    public ModeConfirmedMessage(String mode, String roomId, String playerId, String fillColor, String strokeColor) {
        this(mode, roomId, playerId, fillColor, strokeColor, null);
    }
    @Override public MessageType type() { return MessageType.MODE_CONFIRMED; }
}
