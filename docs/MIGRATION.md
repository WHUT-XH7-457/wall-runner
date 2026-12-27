# WallRunner 迁移指南与兼容性说明（3.0.0 重构）

本文列出本次重构相对基线提交 `4a6bc0c` 的全部外部可见差异、构建配置修复、保留的兼容接口，以及未来清理旧接口时的确认清单与回滚方法。

## 1. 版本与协议兼容性结论

- **项目版本号**：保持 `3.0.0`。计划中建议的 `4.0` 涉及对外发布版本升级，按第 1 节约束需维护者确认后再改。
- **协议版本**：新增可选字段 `version`，当前协议版本常量 `ProtocolVersion.VERSION = 1`。
- **线上格式**：仍为 JSON 文本帧、相同的消息 `type` 小写字符串与原有字段名/类型（`payload` 仍是 `GameState` 的 JSON 字符串，`playerId`/`action`/`roomId` 等字段不变）。
- **旧客户端/旧服务端互通**：
  - 新服务端能解析不含新增可选字段的 3.0.0 旧消息（已有 11 个 3.0.0 fixture 回归测试保证）。
  - 新客户端能解析不含 `tick`/`inputAcks` 的旧 `state`（`tick` 默认 0、`inputAcks` 默认空 map，此时客户端退化为按快照恢复、不依赖确认序列号裁剪输入）。
  - **行为收紧（安全修复，非格式破坏）**：旧客户端若在 `input`/`pong`/`disconnect` 中伪造他人 `playerId`、未加入房间发输入、访客发 `state` 广播，过去会被服务端执行，现在会被拒绝并收到 `error` 消息。正常客户端不受影响。

## 2. 外部可见行为差异（需知悉）

| 项目 | 基线 3.0.0 行为 | 重构后行为 | 说明 |
|---|---|---|---|
| Dedicated / Relay Guest 本地物理 | 客户端本地也跑 `physics.tick` 推进实体，再用网络状态覆盖 | 非权威客户端**不再推进权威世界**，只做输入预测、确认恢复重放与远端插值 | 消除“各算各的再拉扯”现象；这是计划 3.1 明确要求的修复 |
| 输入生效时机 | Dedicated 网络线程收到消息立即改实体（与模拟线程并发） | 进入有界队列，由模拟线程在下一个 tick 消费 | 队列满（默认 256）时丢弃最旧输入并计 `droppedInputCount` |
| 输入确认与序列号 | 无序列号，重连后易重复或错序 | 客户端发 `sequence`，快照回传 `inputAcks`；服务端按 `playerId` 去重 `sequence <= last` | `sequence=0` 或缺省表示旧式无序列输入，兼容处理 |
| 暂停 / 恢复 | 部分模式下只改本地标志，Dedicated 端状态不同步 | 统一发送 `pause` / `resume` 命令；本地 `GameSimulation` 暂停时仍排空命令队列但不推进物理 | 单人、房主端行为一致 |
| 连接身份与 playerId 分配 | 信任 `mode_select.playerId` 或消息内 `playerId`；重连可能生成新实体覆盖 | 默认以服务端会话/分配为准，`SessionManager` 绑定 `session.getId() ↔ playerId`；重连凭 `resumeToken` 恢复原 `playerId` | 防冒用；`clientId` 碰撞不再覆盖其他玩家 |
| 断线重连凭证 | 无 | `room_created` / `joined_room` / `mode_confirmed` 可选携带 `resumeToken`；重连在 `mode_select` 带 `resumePlayerId` + `resumeToken` | token 一次性轮换，TTL 120s；显式 `disconnect` 立即吊销 |
| 断线后离线实体 | Dedicated 离线清理策略不统一 | Dedicated 玩家异常断开后实体离线保留最多 120s（分数保留），过期由写线程清理；期间可凭 token 恢复 | 主动 `disconnect` 立即走 `leavePlayer` |
| 房主退出 Relay 房间 | 访客可能残留房间绑定，收不到明确关闭通知 | 服务端清理访客房间/身份绑定，向访客广播 `room_closed`（新增可选消息类型，旧客户端忽略未知 type 时需按各自策略处理） | 访客收到后 `GameController` 清理回菜单 |
| F11 全屏切换 | `InputService` 用 `setOnKeyPressed` 覆盖场景原有 F11 处理器 | 改用 `addEventHandler`，退出时 `removeEventHandler` | F11 与跳跃键可同时工作 |
| 重复进入游戏 | 控制器/循环/状态为 Spring 单例，存在定时器与监听器累积风险 | 控制器、渲染器、循环、输入全部 prototype；切换场景与关窗前自动 `close()` | 无残留 tick 与重复监听 |
| 设置持久化键 | 网络服务和 UI 各自读写不同 `Preferences` 节点 | 键名、所在节点与默认值全部保持不变（`SettingsRepository` 统一读写，新增键沿用默认值） | 旧用户设置无损保留 |
| 网络发送失败 | 并发 `session.sendMessage` 可能抛异常 | `WebSocketSender` 对同一 session 串行发送并捕获 `IOException`/`RuntimeException` 记录日志 | 不再让广播异常打断模拟循环 |
| SLF4J 日志绑定 | 根 POM 未导入 Boot BOM，传递依赖使 `slf4j-api:1.7.36` 与 Logback 冲突，`spring-boot:run` 启动即报错 | 根 POM `dependencyManagement` 将 `slf4j-api` 对齐为 Spring Boot 3.1.2 自带的 `2.0.7` | 仅构建依赖版本对齐，不改变业务逻辑 |

## 3. 构建配置修复（单独说明）

1. **`javafx-maven-plugin` 版本 `0.0.10` → `0.0.8`**：
   - 基线 `client/pom.xml` 声明的 `0.0.10` 在 Maven Central 不存在（`https://repo.maven.apache.org/maven2/org/openjfx/javafx-maven-plugin/0.0.10/` 返回 HTTP 404，插件 metadata 最高发布版本为 `0.0.8`），基线 README 的 `mvn javafx:run` 命令无法执行。
   - 现修正为 `0.0.8`，JavaFX 依赖版本仍为 `${javafx.version}` = `21.0.7`，**没有任何运行时依赖升级**。
   - 首次在旧缓存环境运行建议加 `-U`：`cd client && mvn -U javafx:run`。
2. **Surefire 固定为 `3.2.5`**：避免 Maven 默认超旧 Surefire（2.12.4）无法识别 JUnit 5 测试导致“构建成功但 0 个测试执行”。同时根 `dependencyManagement` 显式声明 `junit-jupiter:5.9.3`（test scope）供各模块引用。
3. **`slf4j-api` 对齐到 `2.0.7`**：原因见上表。服务端 `spring-boot:run` 与测试均已实测通过。
4. **客户端 `client/pom.xml` 新增 `server` 依赖（`<scope>test</scope>`）**：只用于在同一 JVM 内启动真实 Spring Boot 随机端口服务端做端到端集成测试，打包出的 `client` 生产 jar 不依赖 `server`。

## 4. 协议层新增可选字段与消息（向后兼容）

详见 `docs/PROTOCOL.md` 第 4、5 节。摘要：

- `InputMessage`：`sequence`（long，默认 0）。
- `StateMessage`：`tick`（long，默认 0）、`inputAcks`（`Map<String,Long>`，默认 `{}`）、`roomId`（可选）。
- `mode_select`：可选 `resumePlayerId`、`resumeToken`、`version`。
- `room_created` / `joined_room`：可选 `playerId`（房间创建/加入确认时服务端返回给对应客户端的 canonical ID，用于绑定）与 `resumeToken`。
- `mode_confirmed`：可选 `roomId`、`resumeToken`、`version`。
- `room_closed`：消息类型枚举中包含 `room_closed`，用于房主退出通知访客。
- `ping` / `pong` / `disconnect` 增加可选 `roomId` 用于归属校验；非房主/非绑定连接越权发送会被 `error` 拒绝。

## 5. 保留的 `@Deprecated` 兼容层（本次未删除）

根据计划第 1 节“删除旧接口必须单独说明并获得确认”，以下兼容层本次**全部保留，未删除**：

| 保留项 | 位置 | 兼容用途 | 删除前置条件（建议） |
|---|---|---|---|
| `GamePhysics` 静态门面 | `shared-core/.../physics/GamePhysics.java` | 旧测试或外部调用方静态调用 | 确认全仓库与外部插件无静态调用后删除 |
| `GameEventBus.getInstance()` 全局单例 | `shared-core/.../event/GameEventBus.java` | 旧无参构造子系统回退使用 | 全部子系统改用构造器注入实例总线后 |
| 子系统无参/默认总线构造器（`DeathSystem()`、`ScoreSystem()`、`PlayerCollisionResolver(knockback)` 等） | `shared-core/.../physics/subsystem/` | 兼容基线直接 new 的测试/代码 | 全部调用点改为显式传 `GameEventBus` / `PhysicsEngine` 后 |
| `NetworkMessage` | `server/dto/NetworkMessage.java` | 旧代码编译兼容（已标 `@Deprecated`） | 确认无外部调用方后删除 |
| `send(Map)` / `setOnMessage(Map 回调)` / `IRelayService` 旧 Map 签名 | 客户端 `IWebSocketClient` / `WebSocketClientService`、服务端 `IRelayService` | 旧调用方源码兼容，内部委托 `ProtocolCodec` | 调用方全部改用强类型 DTO 方法后 |
| `Renderer` 空子类、`StateManager`（`@Deprecated @Service`）、`IStateManager` | `client/service/` | 旧 7 参 `GameController` 构造器与旧 `MenuController` 2 参构造器 | 外部不再注入旧构造器后（`MenuController` 主构造器已用 `ClientSettings` 读写昵称） |
| `GameController.Mode`、`static setMode(Mode)`、7 参旧构造器 | `client/controller/GameController.java` | 兼容基线外部测试/FXML 调用习惯 | 确认无外部反射/测试依赖后 |
| `ILocalPhysicsEngine` / `LocalPhysicsEngine` 旧签名参数 | `client/engine/` | 仅出现在兼容构造器签名中 | 删除旧构造器时一并移除 |

**注意**：`Predictor`、`ClientPrediction`、`StateReconciler`、`SnapshotInterpolator` 是新架构正在使用的生产类，不是待删兼容层。

## 6. 未来升级版本号 / 删除兼容层的建议流程

1. 维护者确认发布版本号（例如 `4.0.0`），同步修改根 `pom.xml` `<version>` 与各模块 `<parent><version>`，并决定是否递增 `ProtocolVersion.VERSION`（本次未递增，因为线上 JSON 向后兼容）。
2. 全局搜索第 5 节表格中的类名与方法签名，确认主代码、测试、外部脚本均无引用。
3. 单独提交一个 `chore!: remove deprecated compatibility layer` 提交（破坏性变更，便于 `git revert` 单独回退）。
4. 跑 `mvn -B clean verify` 并核对 Surefire 报告测试数与失败数。

## 7. 回滚方式

- **整体回滚到基线**：仓库保留了基线提交 `4a6bc0c`（不含构建产物）和各阶段独立提交。执行 `git checkout 4a6bc0c`（或 `git revert` 对应阶段提交）即可回到原始代码；注意原始基线的 `javafx:run` 插件版本问题会随之恢复。
- **按阶段回滚**（提交从新到旧，回滚请按逆序）：
  - 阶段 6：`test: add phase 6 integration robustness and lifecycle verification`（及文档提交）→ 仅测试、构建版本对齐与文档，回滚不影响核心玩法结构（但回滚 POM 中的 `slf4j-api` 对齐会重新导致 `spring-boot:run` 日志绑定报错）。
  - 阶段 5：`83f3913` 渲染拆分与 `ClientSettings` / `SettingsRepository`。
  - 阶段 4：`45249b5` 每会话模拟、写线程绑定、输入确认、插值与安全重连。
  - 阶段 3：`2da26c4` 强类型 `shared-protocol` 模块接入。
  - 阶段 2：`d9a9f08` 四模式 `GameSession` 与 prototype 薄控制器。
  - 阶段 1：`305a096` 预测深拷贝隔离、连接身份绑定、Dedicated 输入队列、事件总线注销。
  - 阶段 0/测试基线：`fd4ad3a` 测试依赖固定、基线文档与复现测试。
- 回滚中间阶段可能产生编译冲突（例如回滚阶段 3 协议模块但保留阶段 6 集成测试），推荐整体回滚到某个阶段 tag/提交点而不是跨阶段 cherry-pick 测试。
