package com.wallrunner.protocol.message;

import com.wallrunner.protocol.MessageType;
import com.wallrunner.protocol.ProtocolMessage;

public record RoomClosedMessage(
        String roomId) implements ProtocolMessage {

    @Override
    public MessageType type() { return MessageType.ROOM_CLOSED; }
}
