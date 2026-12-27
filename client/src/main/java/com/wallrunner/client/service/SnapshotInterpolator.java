package com.wallrunner.client.service;

import com.wallrunner.shared.snapshot.GameSnapshot;
import com.wallrunner.shared.snapshot.PlayerSnapshot;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 远端快照缓冲与位置插值：忽略重复/迟到旧 tick，历史缓存固定上限。
 */
public class SnapshotInterpolator {
    public static final int DEFAULT_HISTORY_LIMIT = 30;
    public static final long DEFAULT_DELAY_NANOS = 50_000_000L; // 50ms，大于 Dedicated 默认 16ms 广播周期

    private record Timed(long tick, long timeNanos, GameSnapshot snapshot) {}

    private final Deque<Timed> buffer = new ArrayDeque<>();
    private final int historyLimit;
    private final long delayNanos;

    public SnapshotInterpolator() {
        this(DEFAULT_HISTORY_LIMIT, DEFAULT_DELAY_NANOS);
    }

    public SnapshotInterpolator(int historyLimit, long delayNanos) {
        this.historyLimit = Math.max(4, historyLimit);
        this.delayNanos = Math.max(0L, delayNanos);
    }

    public boolean offer(GameSnapshot snapshot, long receivedAtNanos) {
        if (snapshot == null) return false;
        if (!buffer.isEmpty() && snapshot.tick() <= buffer.peekLast().tick()) return false;
        while (buffer.size() >= historyLimit) buffer.pollFirst();
        buffer.addLast(new Timed(snapshot.tick(), receivedAtNanos, snapshot));
        return true;
    }

    /** 返回包含插值后远端玩家位置的新不可变快照；本地玩家保持给定快照的位置。 */
    public GameSnapshot interpolateRemote(GameSnapshot base, String localPlayerId, long renderTimeNanos) {
        if (buffer.size() < 2) return base;
        long target = renderTimeNanos - delayNanos;
        Timed first = buffer.peekFirst();
        Timed last = buffer.peekLast();
        Timed before = first;
        Timed after = last;

        if (target <= first.timeNanos()) {
            after = first;
        } else if (target >= last.timeNanos()) {
            before = last;
        } else {
            Timed prev = null;
            for (Timed item : buffer) {
                if (item.timeNanos() <= target) prev = item;
                if (item.timeNanos() >= target) {
                    before = prev != null ? prev : item;
                    after = item;
                    break;
                }
            }
        }

        Map<String, PlayerSnapshot> merged = new LinkedHashMap<>(base.players());
        double span = after.timeNanos() - before.timeNanos();
        double alpha = span <= 0 ? 0.0 : Math.max(0.0, Math.min(1.0, (double) (target - before.timeNanos()) / span));
        for (Map.Entry<String, PlayerSnapshot> entry : base.players().entrySet()) {
            String id = entry.getKey();
            if (id.equals(localPlayerId)) continue;
            PlayerSnapshot p0 = before.snapshot().players().get(id);
            PlayerSnapshot p1 = after.snapshot().players().get(id);
            if (p0 != null && p1 != null) {
                double x = p0.x() + (p1.x() - p0.x()) * alpha;
                double y = p0.y() + (p1.y() - p0.y()) * alpha;
                merged.put(id, entry.getValue().withPosition(x, y));
            }
        }
        return base.withPlayers(merged);
    }

    public int size() { return buffer.size(); }
    public void clear() { buffer.clear(); }
}
