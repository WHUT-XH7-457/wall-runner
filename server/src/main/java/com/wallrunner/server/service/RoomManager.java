package com.wallrunner.server.service;

import com.wallrunner.shared.constants.GameConstants;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 房间生命周期与成员元数据管理。
 * 单房间写操作通过房间锁串行化；Dedicated 的物理推进仍由 DedicatedService 模拟队列负责。
 */
@Service
public class RoomManager implements IRoomManager {

    private final Map<String, GameState> rooms = new ConcurrentHashMap<>();
    private final Map<String, String> roomHosts = new ConcurrentHashMap<>();
    private final Map<String, Object> roomLocks = new ConcurrentHashMap<>();

    public String createRoom(String hostSessionId) {
        String roomId = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        return createRoom(roomId, hostSessionId);
    }

    public String createRoom(String roomId, String hostSessionId) {
        if (roomId == null || roomId.isEmpty()) return null;
        if (rooms.putIfAbsent(roomId, new GameState()) != null) return null;
        roomHosts.put(roomId, hostSessionId);
        roomLocks.putIfAbsent(roomId, new Object());
        return roomId;
    }

    public boolean isRoomExists(String roomId) {
        return roomId != null && rooms.containsKey(roomId);
    }

    public GameState getRoom(String roomId) {
        return rooms.get(roomId);
    }

    public String getHost(String roomId) {
        return roomHosts.get(roomId);
    }

    public boolean joinRoom(String roomId, Player player) {
        GameState state = rooms.get(roomId);
        if (state == null || player == null || player.getId() == null) return false;
        synchronized (lockFor(roomId)) {
            if (rooms.get(roomId) != state) return false;
            Player existing = state.getPlayers().get(player.getId());
            if (existing != null) {
                existing.setDisconnected(false);
                existing.setOfflineTime(0);
                existing.setLastPingTime(System.currentTimeMillis());
                existing.setPingAcknowledged(true);
                existing.setPaused(false);
                if (player.getName() != null) existing.setName(player.getName());
                if (player.getFillColor() != null) existing.setFillColor(player.getFillColor());
                if (player.getStrokeColor() != null) existing.setStrokeColor(player.getStrokeColor());
                if (existing.isActive()) {
                    double fallbackY = 0;
                    for (Player p : state.getPlayers().values()) {
                        if (p.isActive() && p.getY() > fallbackY) fallbackY = p.getY();
                    }
                    double spawnY = fallbackY + 300;
                    if (existing.getOfflinePreservedScore() > 0) {
                        existing.setBaseScore(existing.getOfflinePreservedScore());
                        existing.setOfflinePreservedScore(0);
                    }
                    existing.setTimeBonusScore(0);
                    existing.setCoinsCollected(0);
                    existing.setY(spawnY);
                    existing.setJoinOffsetY(spawnY);
                    double camY = spawnY - GameConstants.CANVAS_HEIGHT * GameConstants.CAMERA_OFFSET_RATIO;
                    existing.setCameraY(camY);
                    existing.setCameraTargetY(camY);
                }
                return true;
            }
            state.getPlayers().put(player.getId(), player);
            return true;
        }
    }

    public void leaveRoom(String roomId, String playerId) {
        GameState state = rooms.get(roomId);
        if (state == null || playerId == null) return;
        boolean removeRoom;
        synchronized (lockFor(roomId)) {
            if (rooms.get(roomId) != state) return;
            Player p = state.getPlayers().get(playerId);
            if (p != null && !p.isDisconnected()) {
                long now = System.currentTimeMillis();
                p.setDisconnected(true);
                p.setOfflineTime(now);
                p.setPaused(true);
                p.setOfflinePreservedScore(p.getScore());
            }
            String hostId = roomHosts.get(roomId);
            removeRoom = hostId != null && hostId.equals(playerId);
            if (removeRoom) removeRoomInternal(roomId);
        }
    }

    public void removeRoom(String roomId) {
        if (roomId == null) return;
        synchronized (lockFor(roomId)) {
            removeRoomInternal(roomId);
        }
    }

    private void removeRoomInternal(String roomId) {
        rooms.remove(roomId);
        roomHosts.remove(roomId);
        roomLocks.remove(roomId);
    }

    private Object lockFor(String roomId) {
        return roomLocks.computeIfAbsent(roomId, k -> new Object());
    }

    public Map<String, GameState> getAllRooms() {
        return rooms;
    }

    public Set<String> getRoomMembers(String roomId) {
        GameState state = rooms.get(roomId);
        if (state == null) return Collections.emptySet();
        return new HashSet<>(state.getPlayers().keySet());
    }

    public GameState getRoomState(String roomId) {
        return rooms.get(roomId);
    }

    public void setRoomState(String roomId, GameState state) {
        if (roomId == null || state == null) return;
        rooms.put(roomId, state);
        roomLocks.putIfAbsent(roomId, new Object());
    }
}
