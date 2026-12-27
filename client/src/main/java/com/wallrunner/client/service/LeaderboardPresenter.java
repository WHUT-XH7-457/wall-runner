package com.wallrunner.client.service;

import com.wallrunner.shared.snapshot.GameSnapshot;
import com.wallrunner.shared.snapshot.PlayerSnapshot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 排行榜排序、过滤与展示样式计算；不直接操作 JavaFX 节点。 */
public class LeaderboardPresenter {
    public record Row(String text, String style, String playerId) {}

    public List<Row> buildRows(GameSnapshot state, String localPlayerId, boolean offline, long nowMillis) {
        if (offline || state.players().size() <= 1) return List.of();
        List<PlayerSnapshot> sorted = state.players().values().stream()
                .sorted(Comparator.comparingInt(PlayerSnapshot::score).reversed())
                .toList();
        List<Row> rows = new ArrayList<>();
        for (PlayerSnapshot p : sorted) {
            if (p.disconnected() && p.offlineTime() > 0 && nowMillis - p.offlineTime() > 60_000L) continue;
            StringBuilder text = new StringBuilder().append(p.name()).append(": ").append(p.score());
            if (p.paused() && !p.disconnected()) text.append(" (暂停)");
            if (p.disconnected()) text.append(" [离线]");
            if (!p.active()) text.append(" [死亡]");

            StringBuilder style = new StringBuilder("-fx-text-fill: ").append(p.fillColor()).append("; -fx-font-size: 12px;");
            if (p.id().equals(localPlayerId)) style.append(" -fx-font-weight: bold;");
            if (!p.active()) style.append(" -fx-strikethrough: true;");
            if (p.disconnected()) style.append(" -fx-opacity: 0.4;");
            else if (!p.active()) style.append(" -fx-opacity: 0.6;");
            else if (p.paused()) style.append(" -fx-opacity: 0.7; -fx-font-style: italic;");
            rows.add(new Row(text.toString(), style.toString(), p.id()));
        }
        return rows;
    }
}
