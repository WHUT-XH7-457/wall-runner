# 阶段 0 基线记录（WallRunner 3.0.0）

## 环境与构建

- 原始输入：`wall-runner.zip`（无 `.git` 历史），版本 `3.0.0`。
- 原始压缩包含 `shared-core/target/classes`、`.idea`、`.iml`、`.vscode`；重构分支已用 `.gitignore` 排除构建产物和私有 IDE 配置，原始基线保存在提交 `chore: baseline WallRunner 3.0.0 (without build artifacts)` 与原始 zip 中。
- 验证环境：OpenJDK `21.0.13.1`（Microsoft Build），Maven `3.9.9`（初始沙箱仅有 JDK 17 且无 Maven，已安装 JDK 21 + Maven 并写入 `~/.mavenrc`）。
- 基线命令：`mvn -B clean verify`（首次因下载 JavaFX Linux 原生包超时中断，续跑后成功）。
- 基线 Surefire：仅 `shared-core` 执行测试，`70` 个通过，`0` 失败，`0` 错误，`0` 跳过；`server`、`client` 无测试目录且未声明 JUnit 依赖。Surefire 实际版本 `3.2.5`（后续在根 POM 显式固定，避免默认版本漂移）。
- 基线产物：`shared-core/target/shared-core-3.0.0.jar`、`server/target/server-3.0.0.jar`、`client/target/client-3.0.0.jar`。
- 根 POM 未声明 `<version>` 的 `spring-boot-starter-websocket` 在 `dependencyManagement` 中已有版本 `3.1.2`，构建通过。

## 运行与调度频率

- 服务端入口 `com.wallrunner.server.WallRunnerServer`：`@EnableScheduling` + `@SpringBootApplication`，WebSocket 端点 `/ws/game`，`server.address=0.0.0.0`，`server.port=8080`。
- `application.properties` 写有 `spring.websocket.max-text-message-size=65536`，但 Spring Boot 默认不会因此创建 Servlet WebSocket 容器 buffer 配置；Tomcat 默认文本缓冲可能小于 65536（阶段 3 配置容器工厂）。
- 客户端入口 `com.wallrunner.client.ClientApplication`：Spring `AnnotationConfigApplicationContext` + `FXMLLoader`（`context::getBean`）。`ClientApplication` 与 `ClientSpringConfig` 都声明了 `@ComponentScan`（后者未被 import）。
- 客户端 `GameLoopService`：`Timeline` 周期 `1000/120 ms`（约 120 Hz），回调名为 `deltaMs` 的毫秒值，但 `GameController.onTick` 未使用 `deltaMs` 直接调用一次 `physics.tick(state)`。
- 物理引擎按“帧”步进（`JUMP_SPEED`、`GRAVITY`、`ScoreSystem` 的 `0.016` 累加均为每帧单位）；服务端 `DedicatedService` `@Scheduled(fixedRateString = "${dedicated.tick-ms:8}")`，每 8 ms 调用一次 `GamePhysics.update`（约 125 Hz），默认每 `2` tick 广播一次 STATE（约 16 ms）。

## 线上 JSON 样例（基线代码实际收发）

客户端 → 服务端：
```json
{"type":"mode_select","mode":"dedicated","name":"玩家","clientId":"<uuid>"}
{"type":"mode_select","mode":"relay","role":"create","name":"房主","roomId":"ABC123","clientId":"<uuid>"}
{"type":"mode_select","mode":"relay","role":"join","roomId":"ABC123","name":"访客","clientId":"<uuid>"}
{"type":"input","action":"jump","playerId":"<clientId>"}
{"type":"ping","clientId":"<uuid>","timestamp":1700000000000}
{"type":"pong","playerId":"<id>","roomId":"DEDICATED-MAIN","timestamp":1700000000000}
{"type":"disconnect","playerId":"<id>","roomId":"DEDICATED-MAIN","timestamp":1700000000000}
{"type":"state","payload":"{\"players\":{},\"phase\":\"playing\",...}"}
```
合法 `action` 在客户端代码中出现：`jump`、`start`、`pause`、`resume`、`respawn`。

服务端 / 房主 → 客户端：
- `mode_confirmed`：`type, mode("dedicated"), playerId, fillColor, strokeColor`
- `room_created`：`type, roomId, fillColor, strokeColor`（基线不返回 `playerId`，客户端自行填 `clientId`）
- `joined_room`：`type, roomId, playerId, fillColor, strokeColor`
- `player_joined`：`type, playerId, name, fillColor, strokeColor`
- `pong`：`type`
- `ping`（服务端主动）：`type, roomId, playerId, timestamp`
- `error`：`type, message`
- `state`：`type` 为字符串 `"state"`，`payload` 为 `GameState` JSON 字符串；客户端同时兼容对象 `payload`。

## 基线行为与已确认的实现差异 / 风险

1. **非权威客户端推进世界（现状与目标表格差异）**：README 表格写 Dedicated 由服务端运行权威物理、Relay Guest 只渲染，但 `GameController.onTick` 对 SINGLE、DEDICATED、RELAY_HOST、RELAY_GUEST 全部调用 `physics.tick(state)`。非权威端本地障碍物、帧号、分数与服务器/房主各自推进，仅靠网络包覆盖。按阶段 3.1 与 4 的要求作为独立行为修正迁移，并在迁移指南说明。
2. **预测浅拷贝（已复现）**：新增 `PredictorIsolationTest` 在旧实现上失败，`predict` 后原玩家 `y` 从 `456.0` 变为 `444.35`；`deepClone` 还遗漏 `nextSpawnCameraY`、时间奖励字段、`activeEffects`、难度字段、`nextCollectibleSpawnY`、Player `width/height/offlinePreservedScore/pingAcknowledged/offlineTime/skills` 等。
3. **连接身份信任消息字段（已复现）**：`GameWebSocketHandlerSecurityTest` 在旧实现 5 个测试中 4 失败、1 错误（伪造 `input.playerId`、跨会话重复 `clientId` 劫持玩家、未绑定会话伪造 `disconnect/pong`、转发 input 未覆盖伪造 `playerId`、非法/超限消息静默忽略或强转 ClassCastException 被统一吞成解析错误）。
4. **Dedicated 跨线程修改（已复现）**：`handleInput` 在网络回调线程直接执行 `GamePhysics` 或改字段；`DedicatedServiceQueueTest` 验证调用后下一 tick 前已立即起跳。
5. **事件总线并发与 GC 语义**：`GameEventBus` 使用非线程安全 `LinkedHashSet<WeakReference<...>>` 配合 `ConcurrentHashMap`，并发增删遍历不安全；`WeakReference` 导致仅被总线持有的 lambda 可能被 GC 提前回收；默认构造器私有，子系统无参构造回退全局单例。
6. **状态同步浅拷贝与副作用**：`StateManager.reconcile` 对障碍物/收集物只复制容器，实体仍与网络解析对象共享；`setEffects`/`setSkills` 直接共享列表引用；缺失玩家标记 `disconnected` 但不清理。
7. **Spring 生命周期**：`GameController`、`StateManager`、`GameLoopService`、`Renderer` 均为单例。返回菜单只重置部分字段，`settingsLoaded` 仍为 `true` 但 overlay 子节点留在旧场景；`currentMode` 为静态字段；退出时 `ws` 监听器未解绑。`onClose` 在设置独立页返回菜单依赖静态 `ClientApplication.switchScene`。
8. **房间回收与重连**：房主离开时直接 `rooms.remove`/`roomHosts.remove`，未清理访客 `sessionToRoom` 绑定，也未广播已有的 `room_closed`；基线 `RoomManager.joinRoom` 对已存在 `playerId` 直接重置位置并标记在线（重连保留分数逻辑），但没有所有权凭证。
9. **网络消息限制与类型安全**：`NetworkMessage` 类存在但未接入实际 `Map` 路由；`payload` 为字符串化 JSON 双层编码；强转 `(String)/(Map)` 遇到错误类型抛异常被外层捕获为 `"Invalid message format"`；服务端 ping 发给房间所有会话但用单个 `playerId`。

## 基线性能烟测

- 微基准（非 JMH，仅用于同机前后对比，4 玩家，每批 30,000 次 `PhysicsEngine.update`，两次运行）：`avgTickNanos ≈ 4848.6 ns`、`4365.9 ns`。
- 图形环境：沙箱自带 Xvnc `DISPLAY=:99`（1920x1080），可用于 JavaFX 图形冒烟验证。
