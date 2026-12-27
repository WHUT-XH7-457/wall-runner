package com.wallrunner.protocol;

import java.util.HashMap;
import java.util.Map;

/** 线上小写 type 值枚举；显式白名单，不接受任意类名。 */
public enum MessageType {
    MODE_SELECT("mode_select"),
    INPUT("input"),
    STATE("state"),
    PING("ping"),
    PONG("pong"),
    DISCONNECT("disconnect"),
    MODE_CONFIRMED("mode_confirmed"),
    ROOM_CREATED("room_created"),
    JOINED_ROOM("joined_room"),
    PLAYER_JOINED("player_joined"),
    PLAYER_LEFT("player_left"),
    ROOM_CLOSED("room_closed"),
    ERROR("error");

    private static final Map<String, MessageType> BY_WIRE = new HashMap<>();
    static {
        for (MessageType value : values()) BY_WIRE.put(value.wireName, value);
    }

    private final String wireName;

    MessageType(String wireName) { this.wireName = wireName; }
    public String wireName() { return wireName; }

    public static MessageType fromWire(String wireName) {
        return wireName != null ? BY_WIRE.get(wireName) : null;
    }
}
