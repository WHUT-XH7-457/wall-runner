package com.wallrunner.protocol;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.wallrunner.protocol.message.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 显式类型映射协议编解码器。
 * - 仅根据 type 白名单 switch 到固定 DTO 类，绝不使用 Java 类名或 Jackson 多态默认类型。
 * - 禁止标量自动强转，限制 JSON 嵌套深度与字符串/消息长度。
 * - 保留 3.0.0 的 JSON 字段与 type 字符串；version 字段可选，缺省为 1。
 */
public class ProtocolCodec {
    private final ObjectMapper mapper = ProtocolJson.mapper();
    private final ProtocolValidator validator = new ProtocolValidator();

    public String encode(ProtocolMessage message) {
        validator.validateOutbound(message);
        try {
            JsonNode body = mapper.valueToTree(message);
            ObjectNode envelope = mapper.createObjectNode();
            envelope.put("type", message.type().wireName());
            body.fields().forEachRemaining(e -> {
                if (!"type".equals(e.getKey())) envelope.set(e.getKey(), e.getValue());
            });
            String json = mapper.writeValueAsString(envelope);
            if (json.length() > ProtocolLimits.MAX_MESSAGE_CHARS) {
                throw new ProtocolException(ProtocolException.MESSAGE_TOO_LARGE, "Message exceeds size limit");
            }
            return json;
        } catch (JsonProcessingException e) {
            throw new ProtocolException(ProtocolException.INVALID_FIELD, "Message cannot be encoded", e);
        }
    }

    public ProtocolMessage decode(String json) {
        if (json == null || json.isEmpty()) {
            throw new ProtocolException(ProtocolException.INVALID_JSON, "Message must not be empty");
        }
        if (json.length() > ProtocolLimits.MAX_MESSAGE_CHARS) {
            throw new ProtocolException(ProtocolException.MESSAGE_TOO_LARGE, "Message exceeds size limit");
        }
        final JsonNode root;
        try {
            root = mapper.readTree(json);
        } catch (Exception e) {
            throw new ProtocolException(ProtocolException.INVALID_JSON, "Malformed or over-limit JSON", e);
        }
        if (root == null || !root.isObject()) {
            throw new ProtocolException(ProtocolException.INVALID_JSON, "Message must be a JSON object");
        }
        JsonNode versionNode = root.get(ProtocolVersion.VERSION_FIELD);
        if (versionNode != null && !versionNode.isNull()) {
            if (!versionNode.isIntegralNumber() || versionNode.asLong() != ProtocolVersion.VERSION) {
                throw new ProtocolException(ProtocolException.UNSUPPORTED_VERSION, "Unsupported protocol version");
            }
        }
        JsonNode typeNode = root.get("type");
        if (typeNode == null || typeNode.isNull()) {
            throw new ProtocolException(ProtocolException.MISSING_FIELD, "Message type is required");
        }
        if (!typeNode.isTextual() || typeNode.textValue().isBlank()
                || typeNode.textValue().length() > ProtocolLimits.MAX_TYPE_LENGTH) {
            throw new ProtocolException(ProtocolException.INVALID_FIELD, "Invalid message type field");
        }
        MessageType type = MessageType.fromWire(typeNode.textValue());
        if (type == null) {
            throw new ProtocolException(ProtocolException.UNKNOWN_TYPE, "Unknown message type");
        }

        JsonNode targetRoot = root;
        if (type == MessageType.STATE && root.get("payload") != null && root.get("payload").isObject()) {
            ObjectNode copy = (ObjectNode) root.deepCopy();
            copy.set("payload", TextNode.valueOf(root.get("payload").toString()));
            targetRoot = copy;
        }

        ProtocolMessage message;
        try {
            message = switch (type) {
                case MODE_SELECT -> mapper.treeToValue(targetRoot, ModeSelectMessage.class);
                case INPUT -> mapper.treeToValue(targetRoot, InputMessage.class);
                case STATE -> mapper.treeToValue(targetRoot, StateMessage.class);
                case PING -> mapper.treeToValue(targetRoot, PingMessage.class);
                case PONG -> mapper.treeToValue(targetRoot, PongMessage.class);
                case DISCONNECT -> mapper.treeToValue(targetRoot, DisconnectMessage.class);
                case MODE_CONFIRMED -> mapper.treeToValue(targetRoot, ModeConfirmedMessage.class);
                case ROOM_CREATED -> mapper.treeToValue(targetRoot, RoomCreatedMessage.class);
                case JOINED_ROOM -> mapper.treeToValue(targetRoot, JoinedRoomMessage.class);
                case PLAYER_JOINED -> mapper.treeToValue(targetRoot, PlayerJoinedMessage.class);
                case PLAYER_LEFT -> mapper.treeToValue(targetRoot, PlayerLeftMessage.class);
                case ROOM_CLOSED -> mapper.treeToValue(targetRoot, RoomClosedMessage.class);
                case ERROR -> mapper.treeToValue(targetRoot, ErrorMessage.class);
            };
        } catch (Exception e) {
            throw new ProtocolException(ProtocolException.INVALID_FIELD, "Field types do not match message contract", e);
        }
        validator.validate(message);
        return message;
    }

    /** 兼容旧 Map 回调：键值来自类型安全编码后的 JSON，不包含领域实体引用。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> toLegacyMap(ProtocolMessage message) {
        try {
            return mapper.readValue(encode(message), new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            throw new ProtocolException(ProtocolException.INVALID_FIELD, "Cannot convert message to map", e);
        }
    }

    public ProtocolMessage decodeMap(Map<String, Object> message) {
        if (message == null) throw new ProtocolException(ProtocolException.MISSING_FIELD, "Message map is null");
        try {
            return decode(mapper.writeValueAsString(message));
        } catch (ProtocolException e) {
            throw e;
        } catch (Exception e) {
            throw new ProtocolException(ProtocolException.INVALID_JSON, "Cannot serialize message map", e);
        }
    }

    public String encodeLegacyMap(Map<String, Object> message) {
        return encode(decodeMap(message));
    }

    public ProtocolValidator validator() { return validator; }
}
