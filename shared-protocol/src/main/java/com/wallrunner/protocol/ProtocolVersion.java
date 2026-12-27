package com.wallrunner.protocol;

/** 协议版本常量；旧消息未携带 version 字段时按版本 1 处理。 */
public final class ProtocolVersion {
    public static final int VERSION = 1;
    public static final String VERSION_FIELD = "version";

    private ProtocolVersion() {}
}
