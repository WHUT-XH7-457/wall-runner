package com.wallrunner.client.service;

import javafx.scene.input.KeyCode;

import java.util.LinkedHashSet;
import java.util.Set;

/** 跳跃键绑定解析与序列化（保持逗号分隔 KeyCode.name() 格式）。 */
public final class InputKeyMapper {
    private InputKeyMapper() {}

    public static Set<KeyCode> parseKeys(String csv) {
        Set<KeyCode> keys = new LinkedHashSet<>();
        if (csv != null) {
            for (String part : csv.split(",")) {
                String trimmed = part.trim();
                if (trimmed.isEmpty()) continue;
                try { keys.add(KeyCode.valueOf(trimmed)); } catch (IllegalArgumentException ignored) { }
            }
        }
        if (keys.isEmpty()) keys.add(KeyCode.SPACE);
        return keys;
    }

    public static String serializeKeys(Iterable<KeyCode> keys) {
        StringBuilder sb = new StringBuilder();
        if (keys != null) {
            for (KeyCode key : keys) {
                if (key == null) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append(key.name());
            }
        }
        return sb.length() > 0 ? sb.toString() : "SPACE";
    }
}
