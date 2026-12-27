package com.wallrunner.protocol.message;

import com.wallrunner.protocol.MessageType;
import com.wallrunner.protocol.ProtocolMessage;

public record InputMessage(
        String action,
        String playerId,
        Long sequence,
        Long timestamp,
        String roomId) implements ProtocolMessage {

    @Override
    public MessageType type() { return MessageType.INPUT; }
}
