package com.wallrunner.protocol.message;

import com.wallrunner.protocol.MessageType;
import com.wallrunner.protocol.ProtocolMessage;

public record JoinedRoomMessage(String roomId, String playerId, String fillColor, String strokeColor, String resumeToken)
        implements ProtocolMessage {
    public JoinedRoomMessage(String roomId, String playerId, String fillColor, String strokeColor) {
        this(roomId, playerId, fillColor, strokeColor, null);
    }
    @Override public MessageType type() { return MessageType.JOINED_ROOM; }
}
