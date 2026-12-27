package com.wallrunner.protocol.message;

import com.wallrunner.protocol.MessageType;
import com.wallrunner.protocol.ProtocolMessage;

public record PlayerLeftMessage(
        String playerId) implements ProtocolMessage {

    @Override
    public MessageType type() { return MessageType.PLAYER_LEFT; }
}
