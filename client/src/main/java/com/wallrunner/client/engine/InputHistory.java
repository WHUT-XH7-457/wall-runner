package com.wallrunner.client.engine;

import com.wallrunner.shared.command.GameCommand;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** 有界未确认输入历史；仅在会话模拟/客户端 tick 线程访问。 */
public class InputHistory {
    public static final int DEFAULT_CAPACITY = 120;
    private final Deque<GameCommand> commands = new ArrayDeque<>();
    private final int capacity;
    private long lastRecordedSequence;

    public InputHistory() {
        this(DEFAULT_CAPACITY);
    }

    public InputHistory(int capacity) {
        this.capacity = Math.max(8, capacity);
    }

    public void record(GameCommand command) {
        if (command == null || command.sequence() <= 0) return;
        if (command.sequence() <= lastRecordedSequence) return;
        while (commands.size() >= capacity) commands.pollFirst();
        commands.addLast(command);
        lastRecordedSequence = command.sequence();
    }

    public void removeAcknowledgedThrough(long sequence) {
        if (sequence < 0) return;
        commands.removeIf(c -> c.sequence() <= sequence);
    }

    public List<GameCommand> unconfirmed() {
        return new ArrayList<>(commands);
    }

    public int size() {
        return commands.size();
    }

    public void clear() {
        commands.clear();
        lastRecordedSequence = 0L;
    }
}
