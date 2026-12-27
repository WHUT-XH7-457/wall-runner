package com.wallrunner.protocol;

import com.fasterxml.jackson.annotation.JsonIgnore;

/** 协议消息标记接口；type 由编解码器显式写入 JSON 根字段。 */
public interface ProtocolMessage {
    @JsonIgnore
    MessageType type();
}
