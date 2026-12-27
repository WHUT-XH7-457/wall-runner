package com.wallrunner.protocol.message;

import com.wallrunner.protocol.MessageType;
import com.wallrunner.protocol.ProtocolMessage;

public record JoinedRoomMessage(
        String roomId,
        String playerId,
        String fillColor,
        String strokeColor) implements ProtocolMessage {

    @Override
    public MessageType type() { return MessageType.JOINED_ROOM; }
}
