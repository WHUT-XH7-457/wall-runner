package com.wallrunner.protocol.message;

import com.wallrunner.protocol.MessageType;
import com.wallrunner.protocol.ProtocolMessage;

public record PlayerJoinedMessage(
        String playerId,
        String name,
        String fillColor,
        String strokeColor) implements ProtocolMessage {

    @Override
    public MessageType type() { return MessageType.PLAYER_JOINED; }
}
