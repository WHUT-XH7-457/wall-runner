# WallRunner 架构说明

> 适用版本：3.0.0（重构后架构，协议版本 `version=1`）

## 1. 模块依赖

```text
client ──────┬──> shared-core
             ├──> shared-protocol
             └──> server (仅 test scope，用于真实容器集成测试；生产 jar 不依赖 server)

server ──────┬──> shared-core
             └──> shared-protocol

shared-protocol ──> Jackson（仅 jackson-databind，不依赖 shared-core 或领域实体）
shared-core ──────> 零第三方运行时依赖（仅 JDK 21）
```

- `shared-core`：实体 POJO、物理子系统（`PhysicsEngine`）、常量、会话级事件总线（`GameEventBus`）、命令（`GameCommand`）、不可变快照（`GameSnapshot` 家族）、模拟内核（`GameSimulation`）。
- `shared-protocol`：13 种强类型消息 record、`MessageType` 显式枚举、`ProtocolCodec` 白名单编解码、`ProtocolValidator` 结构/限额校验、`ProtocolVersion`（当前 `1`）。线上仍是 JSON，不引入多态类型标签。
- `server`：WebSocket 网关、会话与房间注册、身份/重连令牌管理、Dedicated 权威房间与调度、Relay 转发。
- `client`：JavaFX 生命周期、`GameSession` 四模式实现、输入/循环、快照渲染与设置存储。

## 2. 核心数据流与线程模型

```text
键盘/鼠标/网络回调
        │
        ▼
GameCommand (playerId, action, sequence, timestamp)   ← playerId 由可信上下文补全
        │
        ▼
有界输入队列 (ArrayBlockingQueue, 默认容量 256，满则丢最旧并计数)
有界任务队列 (默认容量 512，满则拒绝新任务，用于 join/leave 等)
        │
        ▼
GameSimulation 模拟写线程（首个 tick 线程绑定 writerThreadId，其他线程调用 tick 抛异常）
  1. 消费任务队列
  2. 消费输入队列（按 playerId 去重 sequence <= lastSequence，更新 inputAcks）
  3. 若未暂停：physics.update(state, fixedStepSeconds)（固定步长秒制，单帧补偿上限默认 5）
        │
        ▼
GameSnapshot (深度不可变，含 tick、inputAcks 对应序列状态、完整玩家/障碍/收集物字段)
        ├──> 本地渲染（GameRenderer 只读访问，不修改领域实体）
        └──> 网络发布（序列化为 StateMessage JSON，发送端按 WebSocket 会话加锁）
```

- **可变状态边界**：`GameState` 只在 `GameSimulation` 内部可变持有；`GameSnapshot` 内所有集合防御性复制为不可变集合，record 组件均为不可变值；调用 `toGameState()` 每次生成全新可变对象。
- **JavaFX 线程规则**：网络回调线程只向会话队列投递数据（或拷贝快照入快照队列），所有 UI 标签、场景切换、弹窗操作均通过 `Platform.runLater` 或在 FX Application Thread 上执行。渲染循环由 `GameLoopService`（prototype，`Timeline` 驱动）以 120Hz 调用 `session.tick(1.0/120.0)` 和 `render`；暂停时停止物理推进但继续排空输入与渲染，保证 UI 响应。
- **会话资源生命周期**：`GameSession.close()` 幂等关闭 `GameSimulation`（清空队列、关闭事件总线、关闭会话级 `PhysicsEngine` 派生监听）；`GameController.close()` 停循环、关会话、解除输入监听、清理渲染特效、清网络回调。`GameController`、`GameRenderer`、`GameLoopService`、`InputService`、`MenuController`、`SettingsController` 均为 prototype，场景切换前 `ClientApplication` 自动关闭旧控制器。

## 3. 四模式会话设计

`GameSession` 接口（`com.wallrunner.client.session`）：

```java
public interface GameSession extends AutoCloseable {
    void start();
    void tick(double deltaTime);          // 秒
    void submitInput(GameCommand command);
    GameSnapshot getSnapshot();
    SessionStatus getStatus();            // CREATED, RUNNING, PAUSED, CLOSED
    @Override void close();
}
```

| 会话实现 | 权威方 | 内部机制 | 网络行为 |
|---|---|---|---|
| `SinglePlayerSession` | 本地 | `GameSimulation.createSeeded`（独立 `PhysicsEngine` + `GameEventBus` + `Random(seed)`） | 无 |
| `RelayHostSession` | 房主客户端 | 本地权威 `GameSimulation`；访客输入经 `offerRelayInput` 仅入队 | 每 tick 通过 bridge 发送 `StateMessage(payload, tick, inputAcks)`；成员加入/退出通过 `submitTask` 在写线程执行 |
| `DedicatedSession` | 服务端 | 继承 `RemoteAuthoritativeSession`：权威快照队列(容量32，满丢最旧) + 输入历史(容量120) + `StateReconciler` + `SnapshotInterpolator`(历史30) | 发送带 `sequence` 的 `InputMessage`；只消费服务端快照，绝不本地推进权威物理 |
| `RelayGuestSession` | 房主客户端 | 同 `RemoteAuthoritativeSession` | 消费房主快照，输入带序列号发往服务端转发给房主 |

### 3.1 预测恢复与插值（非权威客户端）

1. 本地输入立即记入 `InputHistory`（未确认队列）并交给本地预测表现（`Predictor` 已改为深拷贝，不污染任何权威对象）。
2. 收到权威 `StateMessage` 后：`StateReconciler` 深拷贝权威状态 → 删除 `sequence <= inputAcks.get(localPlayerId)` 的已确认输入 → 重放剩余未确认 `jump`。
3. 远端其他玩家位置由 `SnapshotInterpolator` 按渲染延迟（默认 50ms）在快照历史中插值，与本地预测玩家互不干扰。
4. 乱序/迟到快照（`tick <= lastAppliedTick`）丢弃；断线重连或跨 epoch 时调用 `resetAuthoritativeHistory()` 清空插值缓存与输入历史，并立即清空旧快照队列避免污染新 epoch。

## 4. 服务端结构

- `GameWebSocketHandler`：入口只做 `ProtocolCodec.decode`、权限/身份校验、分发给 `IDedicatedService` / `IRelayService` / `RoomManager` / `SessionManager`。不再解析裸 `Map` 作为业务协议，也不信任消息体里的 `playerId`（以 `SessionManager.getPlayerId(session.getId())` 绑定身份为准）。
- `SessionManager`：维护 `sessionId ↔ playerId`、`sessionId ↔ roomId`、`playerId → session` 一致映射；签发/校验/吊销重连令牌（SHA-256 摘要存储，TTL 120s，一次性轮换，有活跃会话占用时拒绝恢复）；`getBindingStats()` 暴露计数供健康检查与测试。
- `DedicatedService` + `DedicatedRoom` + `SimulationRunner`：每个房间一个 `GameSimulation`（`fixedStepSeconds` 由 `dedicated.tick-ms` 推导，默认 8ms）；所有 `join/leave/heartbeat/startGame/input` 均作为任务或命令提交给 `GameSimulation`；`SimulationRunner.runOnce` 非重入并由定时器调用，服务销毁（`DisposableBean`）时停止调度并关闭所有房间。离线玩家实体保留最长 120s（与重连 TTL 对齐），超时由写线程任务清理。
- `RelayService` / `RoomManager`：维护房主与访客映射、房间码、转发 `InputMessage`（补全 canonical `playerId` 与 `sequence`）与房主 `StateMessage`；房主离开触发房间关闭、清理访客绑定并广播 `RoomClosedMessage`。`Dedicated` 玩家离开只移出玩家并广播 `PlayerLeftMessage`，房间保留供重连/新加入。

## 5. 协议与安全边界

- **白名单 DTO**：`ProtocolCodec` 只反序列化注册的 13 种 `MessageType` 对应 record，不启用 Jackson 多态默认类型；禁用标量强转（`ALLOW_COERCION_OF_SCALARS` 关闭），Jackson StreamReadConstraints 限制嵌套深度 64、字符串长度 65536、数字长度 32。
- **双端限额**：`ProtocolLimits` 限制消息总长度、集合大小、字段长度；Tomcat `ServletServerContainerFactoryBean` 将 `spring.websocket.max-text-message-size`（默认 65536 字节）真正应用到容器缓冲，超限帧由 WebSocket 容器策略断开该连接，不影响其他连接。
- **出站与入站校验分离**：入站 `validate` 严格深度解析并校验 state 结构；出站 `validateOutbound` 做轻量校验避免每次广播重复解析 payload JSON。
- **广播顺序**：服务端对同一 `WebSocketSession` 的发送统一经 `WebSocketSender` 在 `synchronized(session)` 块内完成，避免并发 `sendMessage` 导致 Tomcat 抛 `IllegalStateException`（消息发送失败仅记录警告并关闭/跳过，不中断模拟线程）。

## 6. 渲染与设置

- `GameRenderer`（prototype，`IRenderer` 唯一主实现）组合 6 个专项渲染组件：`WorldRenderer`（背景/墙/障碍/收集物）、`EffectRenderer`（粒子与特效，视觉粒子使用自身随机源，不消耗物理随机序列）、`PlayerRenderer`、`HUDRenderer`、`OverlayRenderer`、`IndicatorRenderer`。
- 绘制严格保持基线顺序，外层 `gc.save()` / `finally gc.restore()` 隔离 `GraphicsContext` 状态。测试将重构后渲染结果与基线 `Renderer` 输出逐像素比较，差异为 0。
- 设置经 `SettingsRepository`（生产实现 `PreferencesSettingsRepository`）加载为内存 `ClientSettings`（字段 volatile，setter 校验回退默认值）。`WebSocketClientService` 只读 `ClientSettings` 获取连接参数与外观颜色，不再直接触碰 `java.util.prefs.Preferences`。
- `InputService` 使用 `scene.addEventHandler(KeyEvent.KEY_PRESSED, ...)` 注册按键监听，`detach()` 时精确移除，不覆盖 `scene.setOnKeyPressed` 上的 F11 全屏快捷键。

## 7. 保留的兼容层

为遵守“删除旧接口需单独确认”，以下类型保留并标记 `@Deprecated`（详细清单与删除前置条件见 `docs/MIGRATION.md`）：

- 静态门面 `GamePhysics`（委托临时默认实例，生产路径已不使用）。
- 全局单例 `GameEventBus.getInstance()`（保留，但生产路径注入会话实例总线）。
- `server.dto.NetworkMessage`、服务端/客户端基于 `Map` 的兼容收发签名（内部委托 `ProtocolCodec`）。
- 客户端 `Renderer`（继承 `GameRenderer` 的无注解子类）、`StateManager`（`@Service` 但仅供旧构造器兼容）、`GameController.Mode` 与 `setMode(Mode)` / 7 参旧构造器、`ILocalPhysicsEngine` / `LocalPhysicsEngine` 旧引擎接口（仅供旧构造器签名兼容）。
- 注：`Predictor` 与 `ClientPrediction` 仍是生产类（`RemoteAuthoritativeSession` 重放未确认输入时使用），已修复为深拷贝隔离，不属于待删兼容层。
