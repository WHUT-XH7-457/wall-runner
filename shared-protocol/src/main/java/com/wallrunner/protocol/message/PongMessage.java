package com.wallrunner.protocol.message;

import com.wallrunner.protocol.MessageType;
import com.wallrunner.protocol.ProtocolMessage;

public record PongMessage(
        String playerId,
        String roomId,
        Long timestamp) implements ProtocolMessage {

    @Override
    public MessageType type() { return MessageType.PONG; }
}
