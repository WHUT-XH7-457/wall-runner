package com.wallrunner.client.service;

import com.wallrunner.shared.snapshot.GameSnapshot;
import com.wallrunner.shared.snapshot.PlayerSnapshot;

import java.util.List;

/** 旁观目标选择与镜头高度计算（纯逻辑，可单测）。 */
public class SpectatorSelector {
    private String targetId;

    public String targetId() { return targetId; }
    public void reset() { targetId = null; }

    public PlayerSnapshot cycle(GameSnapshot snapshot, String localPlayerId) {
        List<PlayerSnapshot> candidates = snapshot.players().values().stream()
                .filter(p -> p.active() && !p.id().equals(localPlayerId))
                .sorted(java.util.Comparator.comparing(PlayerSnapshot::id))
                .toList();
        if (candidates.isEmpty()) {
            targetId = null;
            return null;
        }
        int index = -1;
        for (int i = 0; i < candidates.size(); i++) {
            if (candidates.get(i).id().equals(targetId)) index = i;
        }
        int next = (index + 1) % candidates.size();
        targetId = candidates.get(next).id();
        return candidates.get(next);
    }

    public double resolveCameraY(GameSnapshot snapshot, String localPlayerId) {
        PlayerSnapshot me = snapshot.players().get(localPlayerId);
        if (targetId != null) {
            PlayerSnapshot target = snapshot.players().get(targetId);
            if (target != null && target.active()) {
                return target.cameraY() != 0 ? target.cameraY() : snapshot.cameraY();
            }
            targetId = null;
        }
        return me != null && me.cameraY() != 0 ? me.cameraY() : snapshot.cameraY();
    }
}
