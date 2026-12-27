package com.wallrunner.protocol.message;

import com.wallrunner.protocol.MessageType;
import com.wallrunner.protocol.ProtocolMessage;
import java.util.Map;

public record StateMessage(
        String payload,
        Long tick,
        java.util.Map<String, Long> inputAcks,
        String roomId,
        Long timestamp) implements ProtocolMessage {

    public StateMessage {
        inputAcks = inputAcks == null ? null
                : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(inputAcks));
    }

    @Override
    public MessageType type() { return MessageType.STATE; }
}
