package com.wallrunner.protocol.message;

import com.wallrunner.protocol.MessageType;
import com.wallrunner.protocol.ProtocolMessage;

public record ErrorMessage(
        String message) implements ProtocolMessage {

    @Override
    public MessageType type() { return MessageType.ERROR; }
}
