package com.wallrunner.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wallrunner.protocol.message.*;

/** 协议 DTO 字段、默认值与集合上限校验；权限绑定由会话上下文补充。 */
public class ProtocolValidator {
    private final ObjectMapper mapper = ProtocolJson.mapper();

    public void validate(ProtocolMessage message) { validate(message, true); }
    public void validateOutbound(ProtocolMessage message) { validate(message, false); }

    private void validate(ProtocolMessage message, boolean deepStateValidation) {
        if (message == null) throw error(ProtocolException.MISSING_FIELD, "Message must not be null");
        if (message instanceof ModeSelectMessage m) validateModeSelect(m);
        else if (message instanceof InputMessage m) validateInput(m);
        else if (message instanceof StateMessage m) validateState(m, deepStateValidation);
        else if (message instanceof PingMessage m) {
            maxLen(m.clientId(), ProtocolLimits.MAX_CLIENT_ID_CHARS, "clientId");

            maxLen(m.playerId(), ProtocolLimits.MAX_PLAYER_ID_CHARS, "playerId");
            validOptionalRoom(m.roomId());
            nonNegative(m.timestamp(), "timestamp");
        } else if (message instanceof PongMessage m) {
            maxLen(m.playerId(), ProtocolLimits.MAX_PLAYER_ID_CHARS, "playerId");
            validOptionalRoom(m.roomId());
            nonNegative(m.timestamp(), "timestamp");
        } else if (message instanceof DisconnectMessage m) {
            maxLen(m.playerId(), ProtocolLimits.MAX_PLAYER_ID_CHARS, "playerId");
            validOptionalRoom(m.roomId());
            nonNegative(m.timestamp(), "timestamp");
        } else if (message instanceof ModeConfirmedMessage m) {
            requiredText(m.playerId(), "playerId", ProtocolLimits.MAX_PLAYER_ID_CHARS);
            maxLen(m.resumeToken(), 256, "resumeToken");
        } else if (message instanceof RoomCreatedMessage m) {
            validRoom(m.roomId(), "roomId");
            maxLen(m.playerId(), ProtocolLimits.MAX_PLAYER_ID_CHARS, "playerId");
            maxLen(m.resumeToken(), 256, "resumeToken");
        } else if (message instanceof JoinedRoomMessage m) {
            validRoom(m.roomId(), "roomId");
            requiredText(m.playerId(), "playerId", ProtocolLimits.MAX_PLAYER_ID_CHARS);
            maxLen(m.resumeToken(), 256, "resumeToken");
        } else if (message instanceof PlayerJoinedMessage m) {
            requiredText(m.playerId(), "playerId", ProtocolLimits.MAX_PLAYER_ID_CHARS);
            maxLen(m.name(), ProtocolLimits.MAX_NAME_CHARS, "name");
        } else if (message instanceof PlayerLeftMessage m) {
            requiredText(m.playerId(), "playerId", ProtocolLimits.MAX_PLAYER_ID_CHARS);
        } else if (message instanceof RoomClosedMessage m) {
            if (m.roomId() != null) validRoom(m.roomId(), "roomId");
        } else if (message instanceof ErrorMessage m) {
            requiredText(m.message(), "message", ProtocolLimits.MAX_ERROR_CHARS);
        } else {
            throw error(ProtocolException.UNKNOWN_TYPE, "Unregistered protocol DTO");
        }
    }

    private void validateModeSelect(ModeSelectMessage m) {
        if (m.mode() == null || !(m.mode().equals("dedicated") || m.mode().equals("relay"))) {
            throw error(ProtocolException.INVALID_FIELD, "mode must be dedicated or relay");
        }
        maxLen(m.name(), ProtocolLimits.MAX_NAME_CHARS, "name");
        maxLen(m.clientId(), ProtocolLimits.MAX_CLIENT_ID_CHARS, "clientId");
        if ((m.resumePlayerId() == null) != (m.resumeToken() == null)) {
            throw error(ProtocolException.INVALID_FIELD, "resumePlayerId and resumeToken must be provided together");
        }
        maxLen(m.resumePlayerId(), ProtocolLimits.MAX_PLAYER_ID_CHARS, "resumePlayerId");
        maxLen(m.resumeToken(), 256, "resumeToken");
        if (m.fillColor() != null || m.strokeColor() != null) {
            if (m.fillColor() == null || m.strokeColor() == null
                    || !m.fillColor().matches("#[0-9A-Fa-f]{6}") || !m.strokeColor().matches("#[0-9A-Fa-f]{6}")) {
                throw error(ProtocolException.INVALID_FIELD, "fillColor/strokeColor must be #RRGGBB");
            }
        }
        if ("relay".equals(m.mode())) {
            if (!"create".equals(m.role()) && !"join".equals(m.role())) {
                throw error(ProtocolException.MISSING_FIELD, "relay role must be create or join");
            }
            if ("join".equals(m.role())) validRoom(m.roomId(), "roomId");
            else if (m.roomId() != null) validOptionalRoom(m.roomId());
        } else if (m.roomId() != null) {
            validOptionalRoom(m.roomId());
        }
    }

    private void validateInput(InputMessage m) {
        if (m.action() == null || !java.util.Set.of("jump", "start", "pause", "resume", "respawn").contains(m.action())) {
            throw error(ProtocolException.INVALID_FIELD, "Invalid input action");
        }
        maxLen(m.playerId(), ProtocolLimits.MAX_PLAYER_ID_CHARS, "playerId");
        if (m.sequence() != null && m.sequence() < 0) {
            throw error(ProtocolException.INVALID_FIELD, "sequence must be >= 0");
        }
        nonNegative(m.timestamp(), "timestamp");
        if (m.roomId() != null) validOptionalRoom(m.roomId());
    }

    private void validateState(StateMessage m, boolean deepStateValidation) {
        if (m.payload() == null || m.payload().isEmpty()) {
            throw error(ProtocolException.MISSING_FIELD, "State payload is required");
        }
        if (m.tick() != null && m.tick() < 0) {
            throw error(ProtocolException.INVALID_FIELD, "tick must be >= 0");
        }
        nonNegative(m.timestamp(), "timestamp");
        if (m.roomId() != null) validOptionalRoom(m.roomId());
        if (m.inputAcks() != null) {
            if (m.inputAcks().size() > ProtocolLimits.MAX_INPUT_ACKS) {
                throw error(ProtocolException.LIMIT_EXCEEDED, "inputAcks size exceeds limit");
            }
            for (var entry : m.inputAcks().entrySet()) {
                requiredText(entry.getKey(), "inputAcks key", ProtocolLimits.MAX_PLAYER_ID_CHARS);
                if (entry.getValue() == null || entry.getValue() < 0) {
                    throw error(ProtocolException.INVALID_FIELD, "inputAcks value must be >= 0");
                }
            }
        }
        if (!deepStateValidation) return;
        try {
            JsonNode root = mapper.readTree(m.payload());
            if (root == null || !root.isObject()) {
                throw error(ProtocolException.INVALID_FIELD, "State payload must be a JSON object");
            }
            checkObjectField(root, "players", ProtocolLimits.MAX_PLAYERS);
            checkArrayField(root, "obstacles", ProtocolLimits.MAX_OBSTACLES);
            checkArrayField(root, "collectibles", ProtocolLimits.MAX_COLLECTIBLES);
            checkArrayField(root, "activeEffects", ProtocolLimits.MAX_ACTIVE_EFFECTS);
            JsonNode players = root.get("players");
            if (players != null && players.isObject()) {
                for (JsonNode p : players) {
                    checkArrayField(p, "effects", ProtocolLimits.MAX_PLAYER_LIST_ITEMS);
                    checkArrayField(p, "skills", ProtocolLimits.MAX_PLAYER_LIST_ITEMS);
                }
            }
        } catch (ProtocolException e) {
            throw e;
        } catch (Exception e) {
            throw new ProtocolException(ProtocolException.INVALID_FIELD, "State payload is not valid JSON", e);
        }
    }

    private void checkObjectField(JsonNode root, String field, int maxSize) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) return;
        if (!node.isObject()) throw error(ProtocolException.INVALID_FIELD, field + " must be an object");
        if (node.size() > maxSize) throw error(ProtocolException.LIMIT_EXCEEDED, field + " exceeds size limit");
    }

    private void checkArrayField(JsonNode root, String field, int maxSize) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) return;
        if (!node.isArray()) throw error(ProtocolException.INVALID_FIELD, field + " must be an array");
        if (node.size() > maxSize) throw error(ProtocolException.LIMIT_EXCEEDED, field + " exceeds size limit");
    }

    private void validRoom(String roomId, String field) {
        if (roomId == null || !roomId.matches("[A-Za-z0-9-]{1," + ProtocolLimits.MAX_ROOM_ID_CHARS + "}")) {
            throw error(ProtocolException.INVALID_FIELD, field + " is invalid");
        }
    }

    private void validOptionalRoom(String roomId) {
        if (roomId != null) validRoom(roomId, "roomId");
    }

    private void nonNegative(Long value, String field) {
        if (value != null && value < 0) throw error(ProtocolException.INVALID_FIELD, field + " must be >= 0");
    }

    private void maxLen(String value, int max, String field) {
        if (value != null && value.length() > max) {
            throw error(ProtocolException.LIMIT_EXCEEDED, field + " exceeds length limit");
        }
    }

    private void requiredText(String value, String field, int max) {
        if (value == null || value.isBlank()) throw error(ProtocolException.MISSING_FIELD, field + " is required");
        if (value.length() > max) throw error(ProtocolException.LIMIT_EXCEEDED, field + " exceeds length limit");
    }

    private ProtocolException error(String code, String msg) {
        return new ProtocolException(code, msg);
    }
}
