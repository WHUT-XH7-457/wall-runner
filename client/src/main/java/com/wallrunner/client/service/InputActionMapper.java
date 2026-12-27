package com.wallrunner.client.service;

import com.wallrunner.shared.snapshot.GameSnapshot;
import com.wallrunner.shared.snapshot.PlayerSnapshot;

/** 跳跃/点击主按钮到领域输入命令的纯映射；旁观切换由 SpectatorSelector 处理。 */
public final class InputActionMapper {
    private InputActionMapper() {}

    public static String resolvePrimary(GameSnapshot snapshot, String localPlayerId) {
        if (snapshot == null) return null;
        String phase = snapshot.phase();
        if ("menu".equals(phase) || "gameover".equals(phase)) return "start";
        if (!"playing".equals(phase)) return null;
        PlayerSnapshot me = snapshot.players().get(localPlayerId);
        if (me != null && (!me.active() || me.paused())) return null;
        return "jump";
    }
}
