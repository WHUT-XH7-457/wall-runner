# WallRunner 重构执行报告

> 执行范围：用户授权“根据重构计划完成项目重构”，覆盖 `REFACTOR_PLAN.md` 阶段 0–6。  
> 基线提交：`4a6bc0c`（WallRunner 3.0.0 原始源码清理构建产物后的基线）  
> 当前分支：`refactor/4.0`（分支名为计划建议命名；项目 `<version>` 保持 `3.0.0`，未擅自升版本号）  
> 仓库形态：交付压缩包保留 `.git/` 完整分阶段提交历史，便于审查 `git diff` 与按阶段回滚。

## 总体结果速览

| 指标 | 结果 |
|---|---|
| 全量构建命令 | `mvn -B clean verify` → **BUILD SUCCESS**（45.9s，exit 0） |
| 实际执行测试总数（解析 Surefire `TEST-*.xml`） | **129**（失败 **0**、错误 **0**、跳过 **0**） |
| 基线测试数 | 70（全部保留并通过，未删除任何基线测试） |
| 新增测试数 | 59（含 11 个 3.0.0 协议 fixture 动态参数化用例） |
| 模块测试分布 | `shared-core`: 79 · `shared-protocol`: 15 · `server`: 12 · `client`: 23 |
| 运行时依赖升级 | **无**（Spring Boot 3.1.2 / JavaFX 21.0.7 / Jackson 2.15.2 / JUnit 5.9.3 全部保持原版本） |
| 协议兼容性 | 线上 JSON 字段与类型向后兼容；新增字段全部可选；协议版本号 `1` |
| 旧接口删除 | **未删除任何旧接口/类**，全部标 `@Deprecated` 兼容保留（待维护者确认清单见 `MIGRATION.md` 第 5 节） |

### 第 6 节全部验收命令实测记录

环境：`openjdk version "21.0.13.1"`（Microsoft Build，JAVA_HOME `/usr/lib/jvm/msopenjdk-21-amd64`），`Apache Maven 3.9.9`。以下命令均在根目录串行真实执行，退出码均为 `0`，并逐一解析对应模块 `target/surefire-reports/TEST-*.xml`：

| 命令 | Exit | 耗时 | 本次涉及模块测试数（失败/错误/跳过） |
|---|---|---|---|
| `mvn -B clean verify` | 0 | 45.9s | shared-core 79 + shared-protocol 15 + server 12 + client 23 = **129 (0/0/0)** |
| `mvn -B -pl shared-core -am test` | 0 | 4.4s | shared-core **79 (0/0/0)** |
| `mvn -B -pl server -am test` | 0 | 11.3s | shared-core 79 + shared-protocol 15 + server 12 = **106 (0/0/0)**（`-am` 连带构建依赖模块） |
| `mvn -B -pl client -am test` | 0 | 19.2s | shared-core 79 + shared-protocol 15 + client 23 = **117 (0/0/0)**（client 的 server 测试依赖已在本地仓库就绪） |
| `mvn -B -pl shared-protocol -am test` | 0 | 3.7s | shared-core 79 + shared-protocol 15 = **94 (0/0/0)** |

> 说明：`-pl ... -am` 会把上游依赖模块的测试一并执行，因此表格列出当次实际执行的全部模块测试数；全量唯一测试总数以 `clean verify` 的 **129** 为准。

---

## 阶段 0：建立基线

**阶段 / 任务：** 建立可重复基线、Git 基线提交、基线行为/性能/协议记录与回归复现测试。

**变更文件：**
- `.gitignore`（忽略 `target/`、IDE 文件等）、`pom.xml`（固定 `maven-surefire-plugin:3.2.5`、JUnit `5.9.3` test 依赖声明）
- `docs/BASELINE.md`、阶段 1 复现测试（先复现问题再修复）

**设计决策及理由：**
- 压缩包不含 `.git`，将清理 `target/`、IDE 配置后的原始代码提交为 `4a6bc0c`，所有迁移均在独立分支按阶段提交。
- 基线 POM 未固定 Surefire 版本，Maven 默认 Surefire 2.12.4 会静默跳过 JUnit 5 测试（造成“BUILD SUCCESS 但 0 测试”假象），故固定为 `3.2.5`。
- 环境初始只有 JDK 17 且无 Maven（apt 镜像 502）：安装 Microsoft `msopenjdk-21`（21.0.13.1）并从 Maven Central 安装 Maven 3.9.9，写入 `/root/.mavenrc` 保证后续 shell 会话 `JAVA_HOME` 正确。

**兼容性影响：** 无业务代码改动；仅测试运行环境与基线记录。

**执行命令与实际结果：**
- `mvn clean verify`（基线）：通过，70 个测试全过（JavaFX 原生库首次下载超时，续传重跑成功）。
- 在基线代码上运行新增复现测试，确认真实复现（非纸上谈兵）：
  - `Predictor` 深拷贝隔离测试失败：预测跳跃把原玩家 `y` 从 `456` 改成 `444.35`（共享可变引用污染）。
  - 伪造 `playerId` 发送 `input`：服务端成功让别人起跳。
  - 未绑定会话发送伪造 `disconnect`/`pong`：操作成功。
  - 不同会话使用相同 `clientId` 加入：互相覆盖玩家。
  - 网络线程调用 `handleInput`：立即修改了世界内实体字段（与模拟线程并发写）。
  - 越界/非法字段输入：服务端返回 `0` 个错误响应。

**测试数量 / 失败 / 跳过：** 基线 70 / 0 / 0；复现测试在旧实现上按预期失败（证明测试有效），修复后在阶段 1 转绿。

**未验证事项与风险：** 基线阶段未在图形界面人工逐项点完四种模式的碰撞/死亡/重生全流程；后续通过自动化四模式集成测试与真实 JavaFX 窗口冒烟补足（见阶段 6）。基线 `mvn javafx:run` 因插件 `0.0.10` 不存在而不可用，在阶段 6 查明并最小修复。

**回滚方式：** 基线提交即 `4a6bc0c`。

**下一步建议：** 无（已完成）。

---

## 阶段 1：缺陷与隔离

**阶段 / 任务：** 修复预测浅拷贝、服务端连接身份绑定与越权拒绝、Dedicated 输入有界队列化、事件总线实例化与注销机制。

**变更文件：**
- `shared-core/.../entity/GameStateCopier.java`（新增）
- `client/.../engine/Predictor.java`、`client/.../service/StateManager.java`
- `shared-core/.../event/GameEventBus.java`
- `server/.../handler/GameWebSocketHandler.java`、`server/.../service/DedicatedService.java`、`SessionManager.java`、相关接口兼容 default 方法
- 对应单元测试：`PredictorIsolationTest`、服务端身份/队列安全测试、`GameEventBusLifecycleTest`

**设计决策及理由：**
- `GameStateCopier` 显式深拷贝所有 `GameState` / `Player` / `Obstacle` / `Collectible` 字段（含基线旧 clone 遗漏的 `pingAcknowledged`、`offlineTime`、`skills`、`effects`、`width/height` 等），预测只改副本。
- 身份以 `SessionManager` 中真实 WebSocket `session.getId()` 绑定结果为准；绑定 `playerId` 时不允许其他会话抢占；伪造身份、跨房间、访客发 `state` 等一律回 `error`。
- `GameEventBus` 支持 `new GameEventBus()` 会话实例、`subscribeWithHandle` 返回 `AutoCloseable` 注销句柄、`close()` 幂等清理；`getInstance()` 标 `@Deprecated` 仅作兼容。
- Dedicated 输入进入有界队列，由模拟 tick 消费；队列满丢弃最旧输入并计数。

**兼容性影响：** 正常玩法与协议格式不变；仅恶意/异常消息（伪造他人 ID、未加入房间发输入等）从“被执行”变为“被拒绝并返回 error”。

**执行命令与实际结果：** `mvn -pl server,client -am test` 通过；阶段 1 所有复现测试由红转绿。

**测试数量 / 失败 / 跳过：** 新增阶段 1 回归测试全通过（合并计入后续全量统计，失败 0，跳过 0）。

**未验证事项与风险：** 静态 `GamePhysics` 与全局事件总线此阶段尚未完全从生产路径移除（阶段 4 完成）。

**回滚方式：** `git revert 305a096`（或检出该提交之前状态）。

**下一步建议：** 无（已完成）。

---

## 阶段 2：游戏会话

**阶段 / 任务：** 引入 `GameSession` 接口与四种模式实现、`SessionStatus` 状态机、`GameSessionFactory`、prototype 薄 `GameController` 与场景关闭清理。

**变更文件：**
- `client/.../session/`：`GameSession`、`ClientGameSession`、`SessionMode`、`SessionStatus`、`SessionNetworkBridge`、`AbstractClientGameSession`、`SinglePlayerSession`、`DedicatedSession`、`RelayHostSession`、`RelayGuestSession`、`GameSessionFactory`
- `client/.../controller/GameController.java`（重写为薄控制器）、`ClientApplication.java`（`switchScene(String, SessionMode)`、旧控制器自动 `close`、关窗清理）、`MenuController.java`
- `client/.../config/ClientSpringConfig.java`、`client/.../service/GameLoopService.java`（`@Scope("prototype")`，委托 `FixedStepLoop`）
- 测试：`GameSessionModesTest` 等

**设计决策及理由：**
- `SessionMode` 实例字段替代静态 `currentMode`；每次进入游戏由工厂 `create(SessionMode)` 创建全新会话。
- `GameController`、`GameLoopService` 改为 `@Component @Scope("prototype")`；保留旧 `Mode` 枚举、`@Deprecated setMode(Mode)`（一次性消费）与 7 参兼容构造器。
- 网络回调只投递命令/快照，UI 更新统一走 `Platform.runLater`；暂停只改状态/发命令，不停止渲染 Timeline。

**兼容性影响：** FXML 控制器类名与 `fx:id` 完全未改；旧静态 `setMode` 与旧构造器源码兼容保留。

**执行命令与实际结果：** 会话模式测试与原型生命周期测试通过（四种模式创建、启动、暂停、恢复、关闭后拒绝更新/输入均覆盖）。

**测试数量 / 失败 / 跳过：** 会话与固定步长循环相关测试全部通过（0 失败 / 0 错误 / 0 跳过）。

**未验证事项与风险：** 此阶段非权威会话的预测重放与插值尚未完整接入 `inputAcks`（在阶段 4 完成）。

**回滚方式：** `git revert d9a9f08`。

**下一步建议：** 无（已完成）。

---

## 阶段 3：强类型协议

**阶段 / 任务：** 新建 `shared-protocol` 模块，定义 13 种消息 record DTO、`MessageType`、`ProtocolCodec`、`ProtocolValidator`、限额与版本，接入服务端 Handler 与客户端 `WebSocketClientService`。

**变更文件：**
- 根 `pom.xml`（新增 `<module>shared-protocol</module>`）
- `shared-protocol/pom.xml`（仅依赖 `jackson-databind` 与 test `junit-jupiter`）
- `shared-protocol/src/main/java/com/wallrunner/protocol/`：`ProtocolVersion`、`MessageType`、`ProtocolMessage`、`ProtocolException`、`ProtocolLimits`、`ProtocolCodec`、`ProtocolValidator`、内部 `ProtocolJson` 配置、`message/` 下 13 个 record
- `shared-protocol/src/test/resources/fixtures/*.json`（11 个从基线代码实测结构整理出的 3.0.0 JSON 样例）
- `server/.../handler/GameWebSocketHandler.java`、`server/dto/NetworkMessage.java`（标 `@Deprecated`）、`client/.../service/WebSocketClientService.java`（全部改 `ProtocolCodec` 收发，保留旧 Map API 标 `@Deprecated`）
- `docs/PROTOCOL.md`

**设计决策及理由：**
- 独立模块只依赖 Jackson，不反向依赖 `shared-core` 实体，满足“协议 DTO 不直接暴露可变领域实体”；`payload` 保持 JSON 字符串并通过边界映射转换。
- 显式类型白名单，禁用 Jackson 多态默认类型与标量强转（`ALLOW_COERCION_OF_SCALARS` 关闭）；`StreamReadConstraints` 限制嵌套深度 64、字符串长度 65536、数字长度 32；校验器限制消息长度与集合大小。
- 兼容旧 JSON：可选字段允许缺省，`version` 可选；保留旧 `send(Map)`/`setOnMessage`/`IRelayService` Map 签名内部委托 `ProtocolCodec`。

**兼容性影响：** 无协议不兼容；未知 `type`、错误标量类型（如把字符串传给数字字段）、超限长度/集合返回结构化 `ProtocolException`，网络层转成 `error` 响应且不断开正常连接（超大帧由容器策略处理）。

**执行命令与实际结果：** `ProtocolCodecTest` 15 个测试（11 个 fixture 往返 + 未知类型/缺失字段/错误类型/超限/多键嵌套等边界）全过；`ClientServerProtocolIntegrationTest` 真实 Spring Boot 随机端口容器 + 真实 WebSocket 客户端联机通过。

**测试数量 / 失败 / 跳过：** 本模块 15 / 0 / 0；集成测试计入 client 模块统计。

**未验证事项与风险：** 无已知协议不兼容项。

**回滚方式：** `git revert 2da26c4`。

**下一步建议：** 无（已完成）。

---

## 阶段 4：物理与同步

**阶段 / 任务：** 会话级 `PhysicsEngine`/`GameEventBus`/`Random`、写线程绑定的 `GameSimulation`、深度不可变 `GameSnapshot`、输入序列与 `inputAcks` 确认重放、远端插值、固定步长与补偿上限、安全重连令牌与 Dedicated 房间生命周期。

**变更文件：**
- `shared-core/.../session/GameSimulation.java`
- `shared-core/.../snapshot/`：`GameSnapshot`、`PlayerSnapshot`、`ObstacleSnapshot`、`CollectibleSnapshot`
- `shared-core/.../command/GameCommand.java`
- `shared-core/.../physics/PhysicsEngine.java`（注入 `Random`，删除静态 `RANDOM`）、`ObstacleManager`、`CollectibleManager`（注入 `Random`，去掉 `Math.random()`）、`GamePhysics.java`（标 `@Deprecated`）、子系统兼容构造器标 `@Deprecated`
- `client/.../session/RemoteAuthoritativeSession.java`（快照队列、输入历史、`StateReconciler`、`SnapshotInterpolator`、`resetAuthoritativeHistory`）、四个会话类、工厂与 bridge
- `server/.../service/DedicatedRoom.java`、`SimulationRunner.java`、`DedicatedService.java`（`DisposableBean`、`ensureRoom` 避免 `computeIfAbsent` 递归更新、定向 ping 用 `getSessionForPlayer`）、`SessionManager.java`（SHA-256 摘要、一次性轮换 token、TTL 120s、重放/占用拒绝）、`WebSocketSender.java`
- `client/.../service/WebSocketClientService.java`（内存保存轮换 token、`disconnect()` 与 `sendDisconnect()` 区分、`destroy()` 释放 HttpClient、`StateEnvelope`）
- 测试：`GameSimulationTest`、`DeterministicReplayTest`、`PredictionReconciliationTest`、`DedicatedRoomLifecycleTest`、`ServerRobustnessIntegrationTest`、`ClientServerProtocolIntegrationTest` 扩充

**设计决策及理由：**
- `GameSimulation` 绑定首个 tick 调用线程为 `writerThreadId`，其他线程调用 `tick` 抛 `IllegalStateException`；`submitTask` 与 `trySubmitInput` 只允许入队。
- `inputAcks` 按 `playerId → lastProcessedSequence` 返回；客户端 `StateReconciler` 先恢复权威深拷贝、删除 `sequence <= ack` 的输入，再重放剩余 `jump`；`ack < 0` 异常值保守清空历史。`inputAcks` 在 record 紧凑构造器中做不可变防御复制。
- `SnapshotInterpolator` 保留最近 30 条快照，按默认 50ms 渲染延迟插值远端玩家 x/y，不修改本地预测玩家。
- 重连安全：`resumeToken` 24 字节 `SecureRandom`，服务端只存 SHA-256，使用 `MessageDigest.isEqual` 比对，校验通过立即轮换并返回新 token；有活跃 open 会话占用同一 `playerId` 时拒绝恢复；显式 `disconnect` 立即吊销 token。

**兼容性影响：** 快照 `tick` 与 `inputAcks` 为可选新增字段；旧端不发送时客户端走无 ack 降级路径。Dedicated `pause`/`resume` 与离线保留时长规则明确化（详见 `MIGRATION.md`）。

**执行命令与实际结果：**
- 固定种子回放测试：相同初始状态、种子与输入序列跑多次得到完全一致的状态/位置与事件。
- 双会话并发隔离：两个 `GameSimulation` 独立物理与事件总线，互不串扰；快照发布后后续模拟修改不影响已发布快照。
- 真实容器集成测试：重连恢复原 `playerId` 且 token 轮换，旧 token 重放与伪造 token 均被拒绝；房主退出清理访客并广播 `room_closed`。
- 服务端独立 `spring-boot:run` 启动时发现 `slf4j-api:1.7.36` 与 Logback 冲突致命错误，已通过根 POM 对齐 `slf4j-api:2.0.7` 修复（见“构建配置修复”）。

**测试数量 / 失败 / 跳过：** 新增/更新测试全部通过，0 失败 / 0 错误 / 0 跳过。

**未验证事项与风险：** 重连 token 目前保存在客户端内存（`WebSocketClientService`），客户端进程完全退出后重开不会带旧 token（与原行为一致，不影响断线/关场景重连）。

**回滚方式：** `git revert 45249b5`。

**下一步建议：** 无（已完成）。

---

## 阶段 5：表现层与设置

**阶段 / 任务：** 统一入口 `GameRenderer` 与 6 个专项渲染组件、保持原绘制顺序与 GC 状态隔离、像素级基线对照；`ClientSettings` + `SettingsRepository` 解耦网络与 Preferences；提取旁观、排行榜、输入映射；`InputService` 不覆盖 F11。

**变更文件：**
- `client/.../service/GameRenderer.java`（新增，`@Component @Scope("prototype")`）、`Renderer.java`（改为无 Spring 注解的兼容子类 `extends GameRenderer`）
- `client/.../render/`：`WorldRenderer`、`EffectRenderer`、`PlayerRenderer`、`HUDRenderer`、`OverlayRenderer`、`IndicatorRenderer`、包私有 `CanvasShapes`
- `client/.../settings/`：`ClientSettings`、`SettingsRepository`、`PreferencesSettingsRepository`
- `client/.../config/ClientSpringConfig.java`（注册 `SettingsRepository` 与 `ClientSettings` Bean）
- `client/.../service/WebSocketClientService.java`（彻底移除 `Preferences` 直接访问，读取 `ClientSettings`）、`SettingsController.java`、`MenuController.java`
- `client/.../service/InputService.java`（`addEventHandler`/`removeEventHandler`、`detach()`）、`IInputHandler.java`
- `client/.../service/` 下 `SpectatorSelector`、`LeaderboardPresenter`、`InputKeyMapper`、`InputActionMapper`
- `client/.../IRenderer.java`（default `render(GameSnapshot, ...)`）
- 测试与资源：`GameRendererParityTest`（含 `src/test/resources/renderer-baseline/playing.png`、`menu.png`）、`SettingsAndMappingTest`

**设计决策及理由：**
- 专项渲染器方法体从基线 `4a6bc0c` 的 `Renderer` 机械平移为对 `GameSnapshot` 只读访问，保证坐标、颜色、字体、顺序完全一致；`EffectRenderer` 视觉粒子使用独立 `Random`，不污染物理随机序列。
- `PreferencesSettingsRepository` 保持原有节点（`com/wallrunner/client/controller` 与 `SettingsController` 包节点）和键名不变，新增持久化 `show_fps`/`sound_enabled`/`prediction_enabled` 默认值与原硬编码默认一致；提供双 `Preferences` 注入构造器供测试隔离。
- 旧 `SettingsController` 兼容构造器保留但主路径用 `ClientSettings` + `SettingsRepository`。

**兼容性影响：** 设置格式、键名、默认值与 FXML/CSS 控件 ID 零变化；旧用户配置直接沿用。

**执行命令与实际结果：**
- `GameRendererParityTest`：用 `git show 4a6bc0c` 编译原 `Renderer` 生成基线图，再渲染新 `GameRenderer`，`playing.png` 与 `menu.png` 两帧**像素差异数均为 0**；渲染后 `globalAlpha`/`textAlign`/`lineWidth` 与渲染前完全一致。
- `SettingsAndMappingTest`：损坏偏好安全回退、保存恢复键值一致、网络服务 class 字节码常量池不含 `java/util/prefs/Preferences`、输入映射规则正确。
- `GameControllerUiLifecycleTest`（JavaFX 图形环境运行）：重复进入游戏/退出场景无定时器与监听器累积、场景 F11 不被覆盖、关闭后 `GameLoopService.isRunning()==false`。

**测试数量 / 失败 / 跳过：** 本阶段相关测试全过（含图形生命周期 3 项、像素对照 2 项、设置映射 3 项），0 失败 / 0 错误 / 0 跳过。

**未验证事项与风险：** 基线代码本身只有 `soundEnabled` 布尔设置项，没有实际音频播放引擎/音频资源；本次保持该现状（未新增音效玩法），“音效”验收仅覆盖开关持久化与传递。

**回滚方式：** `git revert 83f3913`。

**下一步建议：** 若后续要加真实音效播放，应监听会话事件总线并在 UI 层播放，不要把音频库塞进 `shared-core`。

---

## 阶段 6：集成与交付

**阶段 / 任务：** 全量与分模块构建验收、四模式回环集成、弱网仿真（RTT 50/100/200ms、抖动、重复输入、临时断线重连）、异常消息与多人退出/房间回收、资源释放与缓存上限检查、基线性能/流量/内存对比、真实独立进程与 JavaFX 窗口冒烟、文档与 README/计划更新、Git 清洁检查。

**变更文件：**
- 根 `pom.xml`（`dependencyManagement` 对齐 `slf4j-api:2.0.7`）
- `client/pom.xml`（`javafx-maven-plugin` `0.0.10` → `0.0.8` 构建修复；test scope `server` 依赖）
- `server/.../service/SessionManager.java`（`BindingStats` 与 `getBindingStats()`）
- `server/.../service/DedicatedService.java`、`server/.../config/WebSocketConfig.java`（`ServletServerContainerFactoryBean` 让 64KB 文本帧限制真正生效）、`WebSocketSender` 等收尾
- `client/.../service/WebSocketClientService.java`（分片缓冲超 65536 字符中止、有界待发消息队列加锁、`DisposableBean` 释放资源）、`GameController.java`（兼容构造器 `@Deprecated`）、`StateManager.java` / `Renderer.java`（类级 `@Deprecated`）
- 新增测试：
  - `client/.../session/FourModeLoopbackIntegrationTest.java`（四模式回环）
  - `client/.../session/NetworkConditionsSimulationTest.java`（虚拟时钟弱网仿真）
  - `client/.../controller/GameControllerUiLifecycleTest.java`
  - `server/.../integration/ServerRobustnessIntegrationTest.java`（异常消息、64KB 超限帧、多人退出、重连重放）
- 文档：重写 `README.md`、新增根目录 `ARCHITECTURE.md`（基线 README 原本引用它但压缩包缺失）、新增 `docs/MIGRATION.md`、本报告，更新 `docs/PROTOCOL.md`、`docs/BASELINE.md`、`REFACTOR_PLAN.md`。

**设计决策及理由：**
- 网络仿真测试使用**虚拟时钟**（不 `Thread.sleep`），避免 CI 抖动导致测试不稳定；明确以 **RTT（往返时延）** 标注测试参数，单向基础延迟 = RTT/2。
- `FourModeLoopbackIntegrationTest` 在真实服务端或回环桥接下验证 Single、Dedicated、Relay Host、Relay Guest 四种会话端到端输入-快照-渲染数据流。
- 按“删除旧接口需单独确认”约束，本阶段**未执行**“删除确认无引用的兼容层”勾选动作，而是补齐 `@Deprecated` 标注与《待确认删除清单》。

**兼容性影响：** 详见 `docs/MIGRATION.md`；无未说明的协议破坏，无运行时依赖升级。

**执行命令与实际结果：**

1. **第 6 节 5 条构建测试命令**：全部 exit 0，Surefire XML 统计见本报告开头表格（全量 129 个，失败 0 / 错误 0 / 跳过 0）。
2. **弱网与异常输入场景实测**（`NetworkConditionsSimulationTest` 与 `ServerRobustnessIntegrationTest`）：
   - 弱网仿真输出（RTT 均为往返时延，重复率/抖动按场景注入）：
     | 场景参数 | 实测平均 RTT | 输入历史峰值 | 插值历史峰值 | 收敛后位置残差 |
     |---|---|---|---|---|
     | 50ms 延迟 | 50.0ms | 1 | 30（上限内） | 0.0000 |
     | 100ms 延迟 | 100.0ms | 1 | 30 | 0.0000 |
     | 200ms 延迟 | 200.0ms | 2 | 30 | 0.0000 |
     | 100ms + 抖动 + 重复输入 | 103.1ms | 1 | 30 | 0.0000 |
     | 200ms + 抖动 + 重复输入 + 600ms 临时断线后重连 reset | 200.2ms | 4 | 30 | 0.0000 |
   - 服务端异常消息：非法 JSON、错误字段类型、未知 `type` 每条均收到 `error` 且原 WebSocket 连接保持可用，可继续合法加入房间。
   - 超 64KB 帧：Tomcat WebSocket 容器按配置关闭该超限连接（实测日志 `[ROBUSTNESS] oversize handled by websocket close policy`），服务端其他连接与后续 tick 完全正常。
   - 多人退出与房间回收：Relay 房主退出清理访客绑定并广播 `room_closed`；Dedicated 离开只移除玩家并广播 `PlayerLeftMessage`；`SessionManager.getBindingStats()` 验证退出后 `playerId`/`roomId` 绑定清零无泄漏。
3. **真实独立进程与 JavaFX 窗口冒烟**（`DISPLAY=:99` Xvnc 环境）：
   - 独立服务端：`cd server && mvn -B spring-boot:run -Dspring-boot.run.arguments="--server.port=18089 --dedicated.tick-ms=8"` → 日志 `Started WallRunnerServer in 1.441 seconds`。裸 JDK HttpClient WebSocket 冒烟：`confirmed=true stateWithTick=true`。
   - 独立客户端：修复插件版本后执行 `cd client && mvn -B -U javafx:run` 成功拉起窗口 `墙间跑酷 — 联机版`（640x780）。
     - 主菜单完整渲染（截图确认标题、昵称框、四个模式入口、设置按钮均正常）。
     - 点击“开始单人游戏”→ 左上角“本地游戏”、FPS 120、3 颗心、分数/高度正常增长，发送空格键成功跳跃换墙；点击“暂停”弹出“游戏暂停”遮罩与“继续游戏/游戏设置/返回菜单”按钮；点击“返回”弹出确认对话框并正常回主菜单。
     - 点击“进入公共服务器”（指向 127.0.0.1:18089）→ 左上角绿点“**已连接**”，成功渲染服务端权威世界（尖刺障碍、星星收集物、分数 103/高度 93、玩家状态同步）。
     - 服务端日志无未捕获异常；`WebSocketSender` 对已关闭会话只记一条 WARN 不抛异常。
     - 冒烟结束后已终止全部客户端/服务端测试进程、还原 `Preferences` 中临时修改的 `server_address`/`server_port` 键，确认无残留进程与配置污染。
   - 备注：沙箱 Xvnc 无窗口管理器，F11 窗口尺寸变化未在无 WM 环境下单独肉眼测量；F11 不被 `InputService` 覆盖已由 `GameControllerUiLifecycleTest` 通过真实 KeyEvent 验证。

4. **性能、流量与内存对比（基线 `4a6bc0c` vs 重构后）**

   测试方法：同一台机器、同一 JDK 21、独立 fork JVM 交替运行，避免 JIT/编译缓存交叉干扰；为微基准烟测而**非 JMH**（结果存在正常波动，看量级趋势）。

   | 项目 | 基线 3.0.0 | 重构后 | 差异与评估 |
   |---|---|---|---|
   | `PhysicsEngine.update` 单次耗时（4 玩家，30,000 次/轮，取第 3 轮） | 三次测量 2023.6 / 1824.9 / 2244.8 ns（约 **1.82–2.24 μs**） | 三次测量 1701.5 / 1419.3 / 1602.7 ns（约 **1.42–1.70 μs**） | **无性能退化**（略快，主要来自实例化调用消除静态跳转与热点内联差异） |
   | 客户端物理步长频率 | Timeline 120Hz，固定按帧调用 | Timeline 120Hz，`FixedStepLoop` 固定步长 `1/120s`，单帧最多补偿 5 tick | 正常帧率下频率一致；大卡顿补偿上限防止“死亡螺旋” |
   | 服务端模拟/广播频率 | 默认 8ms tick（`dedicated.tick-ms`） | 默认 8ms tick（`dedicated.tick-ms` 可配，默认不变） | 一致 |
   | 网络包大小（4 玩家、20 障碍、3 收集物） | payload JSON 7310B + 旧外层 JSON 外层后总计 **8445B** | 新外层 JSON **8515B**（payload 7310B + `tick`/`inputAcks`） | 每帧 **+70B（+0.83%）**；按 16ms 广播估算每房间下行每客户端约 **+4375B/s（≈4.28 KiB/s）** |
   | 不可变快照创建成本 | 无快照层（直接共享可变 `GameState`） | `GameSnapshot` 深不可变快照平均 **~3.68 μs/次** | 新增安全隔离成本极低；16ms 广播下仅占单核约 0.02% |
   | 快照转 JSON 发送成本 | 直接序列化可变 `GameState` **~33.84 μs/次** | `snapshot.toGameState()` 全新可变副本 + Jackson 序列化 **~79.18 μs/次** | 每 16ms 广播多约 **45 μs**（单核占用约 +0.28%），换取了零并发污染与发送安全 |
   | 内存与对象泄漏 | 单例控制器/循环/全局事件总线长期持有监听器；快照即原对象引用 | 快照每次分配全新不可变 record（年轻代 GC 回收，短命对象无晋升压力）；会话 close 清空队列、关闭事件总线与快照缓存 | 无跨局残留；输入队列(256)、任务队列(512)、快照队列(32)、输入历史(120)、插值历史(30)、`inputAcks` map(上限256 key/会话内玩家) 全部有硬上限 |
   | 帧率（真实窗口冒烟） | 基线 Timeline 120Hz | 实测 HUD 显示 FPS **120–123**（Dedicated 联机画面） | 正常满帧，无明显退化 |

**测试数量 / 失败 / 跳过：** 最终全量 **129 / 0 / 0 / 0**（测试数 / 失败 / 错误 / 跳过）；分模块 79 / 15 / 12 / 23。未删除或注释掉任何原有测试；没有为通过构建而吞异常。

**未验证事项与风险（如实列出）：**
1. **跨物理机公网/局域网多人实测未做**：沙箱内所有验证均为本机回环（127.0.0.1）与虚拟网络模型，未在真实不同设备、不同 NAT/公网丢包环境下长时间对战。
2. **多小时 soak（长时间耐久）测试未做**：自动化测试均为秒级到十秒级场景；缓存与队列上限有断言保护，但未连续运行数小时观察堆内存曲线。
3. **音效硬件未验证**：基线本身无音频播放实现，仅验证了 `soundEnabled` 设置的持久化与读取。
4. **基线分支图形界面逐子行为人工对照未完整执行**：碰撞击退、3 命耗尽淘汰、死亡观战切换等细节逻辑由物理子系统保留与集成测试覆盖，但未在基线分支与重构分支分别开窗口人工逐项操作比对。
5. **无 WM 环境下 F11 窗口尺寸视觉效果未肉眼确认**：`GameControllerUiLifecycleTest` 已证明 F11 KeyEvent 触发到场景处理器且未被输入监听吞掉。
6. **Relay Host 公网直连依赖服务端转发**：Relay 模式走 WebSocket 中转而非真正 UDP P2P（保持基线架构，未引入新传输技术）。

**回滚方式：** 本阶段提交为 `test: add phase 6 integration robustness and lifecycle verification` 及紧随的文档提交；文档提交可单独 `git revert`，测试与构建配置提交回滚时注意保留 `slf4j-api:2.0.7` 对齐，否则 `spring-boot:run` 会复现 SLF4J 冲突。

**下一步建议：**
- 请维护者审阅并决定是否：
  1. 将项目版本号升至 `4.0.0`（本次未改版本号）。
  2. 按 `docs/MIGRATION.md` 第 5 节清单删除 `@Deprecated` 兼容层（本次未删任何旧接口）。
- 若需上线公网，建议在真实多设备环境补做弱网丢包测试与 2 小时以上 soak 测试，并在反向代理层限制 WebSocket 连接速率（防 `mode_select` 洪峰）。

---

## Git 提交历史与仓库卫生检查

提交序列（`git log --oneline`，从新到旧）：

```text
ed9f0a3 test: add phase 6 integration robustness and lifecycle verification
docs: complete architecture, migration guide and phase 6 reports (见最新提交)
83f3913 refactor(phase-5): split game renderer and centralize ClientSettings repository
45249b5 refactor(phase-4): per-session simulation, writer confinement, acks, interpolation and secure reconnect
2da26c4 refactor(phase-3): add typed shared-protocol module and wire gateway/client codec
d9a9f08 refactor(phase-2): introduce four mode game sessions and thin prototype controller
305a096 refactor(phase-1): isolate prediction, bind connection identity, queue dedicated inputs
fd4ad3a docs: record stage 0 baseline and regression reproduction tests
4a6bc0c chore: baseline WallRunner 3.0.0 (without build artifacts)
```

仓库卫生核查：
- `git ls-files` 检查无 `target/`、`*.class`、`.idea/`、`*.iml`、`.vscode/`、密钥或临时文件被跟踪。
- 所有 `.vscode/`、本地 `target/` 构建产物均未打包进交付 zip（但 `.git/` 完整保留）。
- 所有阶段均先写复现/回归测试再改实现，未删除基线测试，未用 `@Disabled` 或空 `catch` 掩盖失败。
