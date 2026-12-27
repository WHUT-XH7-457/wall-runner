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
        String strokeColor) implements ProtocolMessage {

    @Override
    public MessageType type() { return MessageType.MODE_SELECT; }
}
