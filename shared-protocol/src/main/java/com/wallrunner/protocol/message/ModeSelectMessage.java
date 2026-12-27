package com.wallrunner.protocol.message;

import com.wallrunner.protocol.MessageType;
import com.wallrunner.protocol.ProtocolMessage;

public record ModeSelectMessage(
        String mode,
        String role,
        String roomId,
        String name,
        String clientId,
        String fillColor,
        String strokeColor,
        String resumePlayerId,
        String resumeToken) implements ProtocolMessage {

    public ModeSelectMessage(String mode, String role, String roomId, String name,
                             String clientId, String fillColor, String strokeColor) {
        this(mode, role, roomId, name, clientId, fillColor, strokeColor, null, null);
    }

    @Override public MessageType type() { return MessageType.MODE_SELECT; }
}
