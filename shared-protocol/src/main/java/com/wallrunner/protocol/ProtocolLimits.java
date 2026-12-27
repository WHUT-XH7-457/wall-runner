package com.wallrunner.protocol;

/** 消息长度、嵌套深度与领域集合大小的硬上限。 */
public final class ProtocolLimits {
    public static final int MAX_MESSAGE_CHARS = 65_536;
    public static final int MAX_JSON_DEPTH = 64;
    public static final int MAX_JSON_STRING_CHARS = 65_536;
    public static final int MAX_TYPE_LENGTH = 40;
    public static final int MAX_NAME_CHARS = 64;
    public static final int MAX_PLAYER_ID_CHARS = 128;
    public static final int MAX_CLIENT_ID_CHARS = 128;
    public static final int MAX_ROOM_ID_CHARS = 64;
    public static final int MAX_ERROR_CHARS = 512;
    public static final int MAX_PLAYERS = 64;
    public static final int MAX_OBSTACLES = 1_000;
    public static final int MAX_COLLECTIBLES = 256;
    public static final int MAX_ACTIVE_EFFECTS = 128;
    public static final int MAX_PLAYER_LIST_ITEMS = 64;
    public static final int MAX_INPUT_ACKS = 64;

    private ProtocolLimits() {}
}
