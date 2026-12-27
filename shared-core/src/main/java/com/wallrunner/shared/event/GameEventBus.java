package com.wallrunner.shared.event;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 会话级游戏事件总线。
 *
 * 订阅期间由总线强引用持有监听器，避免监听器被 GC 意外回收；
 * 通过 unsubscribe、Subscription.close 或 close 显式注销。
 * 发布与订阅/退订可在不同线程安全并发执行。
 *
 * getInstance() 仅为尚未迁移的旧代码保留，新的会话应通过构造器创建独立实例。
 */
public class GameEventBus implements AutoCloseable {

    private static final GameEventBus INSTANCE = new GameEventBus();

    public static GameEventBus getInstance() {
        return INSTANCE;
    }

    private final Map<GameEvent.EventType, CopyOnWriteArrayList<Consumer<GameEvent>>> listeners =
            new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public GameEventBus() {}

    public void subscribe(GameEvent.EventType type, Consumer<GameEvent> listener) {
        if (type == null || listener == null) throw new IllegalArgumentException("type/listener must not be null");
        if (closed.get()) throw new IllegalStateException("Event bus is closed");
        listeners.computeIfAbsent(type, k -> new CopyOnWriteArrayList<>()).add(listener);
    }

    /** 返回可关闭的订阅句柄，关闭句柄后自动退订。 */
    public Subscription subscribeWithHandle(GameEvent.EventType type, Consumer<GameEvent> listener) {
        subscribe(type, listener);
        return new Subscription(type, listener);
    }

    public void unsubscribe(GameEvent.EventType type, Consumer<GameEvent> listener) {
        List<Consumer<GameEvent>> list = listeners.get(type);
        if (list == null) return;
        list.removeIf(existing -> existing == listener);
        if (list.isEmpty()) listeners.remove(type, list);
    }

    public void publish(GameEvent event) {
        if (event == null || closed.get()) return;
        List<Consumer<GameEvent>> list = listeners.get(event.getType());
        if (list == null) return;
        for (Consumer<GameEvent> listener : list) {
            if (closed.get()) return;
            listener.accept(event);
        }
    }

    public void clear() {
        listeners.clear();
    }

    public int listenerCount(GameEvent.EventType type) {
        List<Consumer<GameEvent>> list = listeners.get(type);
        return list == null ? 0 : list.size();
    }

    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            listeners.clear();
        }
    }

    public final class Subscription implements AutoCloseable {
        private final GameEvent.EventType type;
        private final Consumer<GameEvent> listener;
        private final AtomicBoolean active = new AtomicBoolean(true);

        private Subscription(GameEvent.EventType type, Consumer<GameEvent> listener) {
            this.type = type;
            this.listener = listener;
        }

        public boolean isActive() {
            return active.get() && !closed.get();
        }

        @Override
        public void close() {
            if (active.compareAndSet(true, false)) {
                unsubscribe(type, listener);
            }
        }
    }
}
