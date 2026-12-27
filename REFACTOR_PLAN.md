# WallRunner 重构实施计划

> 基线：3.0.0 · 建议目标：4.0（版本号待确认）  
> 用途：开发者及 Coding Agent 的分阶段实施规范  
> 状态：待实施；本文不是已完成的变更记录。

## 1. 目标与约束

保留现有玩法、Java 21、Maven、JavaFX、Spring Boot、WebSocket，以及 Single、Dedicated、Relay Host、Relay Guest 四种运行模式。以游戏会话为中心，以模拟线程为唯一状态写入者，以不可变快照为跨边界数据，以强类型协议连接客户端和服务端。

- 不擅自修改玩法、数值、键位、界面、存档或联机协议的外部行为。
- 不全面重写物理子系统，不引入 ECS、微服务、数据库或新网络传输技术。
- 不为拆分类而拆分类；接口须有明确的替换、隔离或测试价值。
- 协议不兼容、依赖升级、玩法修正及删除旧接口必须单独说明并获得确认。
- 每阶段独立提交；先测试后迁移；不得通过删除测试或吞掉异常来通过构建。

## 2. 现状与风险

当前 Maven 模块为 `shared-core`、`client`、`server`。根 POM 使用 Java 21、JavaFX 21.0.7、Spring Boot 3.1.2、Jackson 2.15.2、JUnit Jupiter 5.9.3。

| 优先级 | 现有位置（类名） | 问题与处理方向 |
|---|---|---|
| P0 | Predictor | deepClone 仅复制容器，内部可变实体共享；补充隔离测试并修复 |
| P0 | GameWebSocketHandler | 输入身份取自消息字段，需验证并绑定真实连接身份 |
| P0 | DedicatedService | 输入处理与定时模拟可能并发修改状态，统一写入入口 |
| P0 | GamePhysics / GameEventBus | 静态引擎和全局事件总线，改为会话级生命周期 |
| P0 | GameController / StateManager | 模式、状态所有权、预测与校正职责交织 |
| P1 | NetworkMessage / WebSocketClientService | Map 消息及字符串字段缺少统一契约 |
| P1 | Renderer / SettingsController | 渲染职责集中，设置与网络服务耦合 |
| P1 | GameLoopService | 模拟与渲染调度需要解耦 |
| P1 | client / server | 补充会话、协议、并发及集成测试 |

以上为静态审查结论；并发风险及实际联机影响尚需复现。不要把潜在风险直接当作已复现故障。

## 3. 目标架构

```text
client ──────┬──> shared-core
             └──> shared-protocol (新增，建议)
server ──────┬──> shared-core
             └──> shared-protocol
```

共享模块不得依赖 client 或 server；协议模块优先保持独立，领域实体与传输 DTO 通过边界映射转换。若协议规模不足以支持独立 Maven 模块，可先使用独立包，经评审后再提取。

### 3.1 模式与状态所有权

| 模式 | 权威模拟 | 非权威客户端职责 |
|---|---|---|
| Single | 本地客户端 | 无 |
| Dedicated | 服务端 | 本地输入预测、校正、远端插值 |
| Relay Host | 房主客户端 | 房主发布权威快照 |
| Relay Guest | 房主客户端 | 接收快照、插值，可选本地预测 |

禁止非权威客户端无条件推进权威世界。若现有行为与表格不同，先记录差异，再作为独立行为修复实施。

### 3.2 建议接口（设计草案，非现有 API）

```java
public interface GameSession extends AutoCloseable {
    void start();
    void tick(double deltaTime);
    void submitInput(GameCommand command);
    GameSnapshot getSnapshot();
    SessionStatus getStatus();
    @Override void close();
}
```

`deltaTime` 单位统一为秒；若既有引擎按帧更新，先用适配器维持原步长，不直接修改所有速度常量。`start/close` 生命周期应可测试，关闭后不得继续接受输入或更新。具体线程归属由实现定义并记录。

- `GameState`：模拟内部可变状态，不跨线程共享。
- `GameSnapshot`：深度不可变的渲染/同步快照；record 内的集合也需防御性复制，元素同样不可变。
- `GameCommand`：不可变输入命令；网络身份由可信会话上下文补全。
- `StateMessage`：网络 DTO，不直接暴露可变领域实体。
- `GameSimulation`：持有每会话独立的物理引擎、事件总线、随机源及状态。

数据流：输入 → 有界命令队列 → 模拟线程 → 快照 → 渲染与网络发布。网络回调不得直接修改模拟实体；JavaFX UI 更新须在 FX Application Thread 执行。

## 4. 分阶段实施

以下文件均以模块的 `src/main/java/com/wallrunner/` 为基准；测试放在相应 `src/test/java`。新类名称为建议，允许在保持职责不变的前提下调整。工期为单人开发粗估，共 24 个工作日，不是交付承诺。

### 阶段 0：建立基线（2 天）

- [x] 确认 Git 状态，建立重构分支；若压缩包不含 Git 历史，先保存原始基线。
- [x] 检查根 POM、各模块 POM、README、FXML、配置及测试目录。
- [x] 在 JDK 21 + Maven 环境运行 `mvn clean verify`，记录失败原因、实际测试数量和构建产物。
- [ ] 按 README 启动客户端和服务端，记录四种模式的连接、移动、跳跃、碰撞、死亡、重生、退出、重连等现有行为。（阶段 6 已完成独立进程按 README 启动、Single/Dedicated 图形冒烟、四模式自动化回环与重连测试；但未在基线分支与重构分支分别开窗口人工逐项对照碰撞/死亡/重生全流程，故保留未勾，详见 `docs/REFACTOR_REPORT.md`）
- [x] 记录物理更新频率、网络消息样例、性能及已知缺陷；建立协议 fixture。（频率/样例/性能/已知缺陷已记录于 `docs/BASELINE.md`，11 个 3.0.0 协议 fixture 位于 `shared-protocol/src/test/resources/fixtures/`）

**验收：** 有可重复的构建和运行步骤、测试报告及行为基线。基线无法运行时暂停结构迁移，先处理环境或构建问题。

### 阶段 1：缺陷与隔离（3 天）

涉及：`client/engine/Predictor.java`、`client/service/StateManager.java`、`server/handler/GameWebSocketHandler.java`、`server/service/DedicatedService.java`、`shared/event/GameEventBus.java`。

- [x] 为 Predictor 编写复制隔离测试，覆盖 Player、Obstacle、Collectible 及所有 GameState 字段；核对原有复制方法遗漏字段。
- [x] 修复浅拷贝；验证预测不会修改权威状态。
- [x] 服务端依据已认证/绑定的连接身份及房间成员关系确定玩家；拒绝伪造身份、越房间操作及无效消息。
- [x] 将 Dedicated 输入加入有界队列，由模拟 tick 消费；明确队列溢出、断开与房间关闭策略。
- [x] 为事件订阅建立明确注销机制；引入可注入事件总线，暂保留旧入口以便迁移。

**验收：** 复制隔离、身份伪造拒绝、输入与 tick 并发、退出后无事件串扰等回归测试通过；旧玩法保持可用。

### 阶段 2：游戏会话（4 天）

涉及：`client/controller/GameController.java`、`client/controller/MenuController.java`、`client/config/ClientSpringConfig.java`、`client/service/GameLoopService.java`、`client/engine/LocalPhysicsEngine.java`。

- [x] 新增 `client/session/GameSession`、`SessionStatus`、会话工厂和必要的适配器。
- [x] 先提取 SinglePlayerSession，再提取 DedicatedSession、RelayHostSession、RelayGuestSession；每次只迁移一种模式。
- [x] 将输入路由、状态同步、开始/暂停/结束等业务生命周期从 Controller 迁出。
- [x] 将静态 currentMode 替换为会话实例属性；检查 Spring Bean 作用域及 FXML 控制器创建方式。
- [x] Controller 仅负责 UI 绑定、输入转发和快照展示；退出时关闭会话并释放监听器。

**验收：** 四种模式均可启动和退出；重复进入游戏不会累积定时器或监听器；模式切换无旧状态泄漏。

### 阶段 3：强类型协议（4 天）

涉及：根 `pom.xml`、各模块 POM、`server/dto/NetworkMessage.java`、`server/handler/GameWebSocketHandler.java`、`client/service/WebSocketClientService.java`、`server/service/RelayService.java`。

- [x] 盘点所有消息类型、方向、字段、默认值和权限，形成协议清单。
- [x] 新建 `shared-protocol`（或先建独立包），定义消息 DTO、类型枚举、编解码器、校验器及协议版本。
- [x] 用 Jackson 显式类型映射，不接受任意 Java 类名反序列化；限制消息长度和集合大小。
- [x] 保留现有 JSON 字段和类型作为迁移兼容层；确需破坏兼容时先定义版本协商及错误响应。
- [x] 逐种替换 Map 消息为 ProtocolCodec 编解码；旧 `send(Map)` / `setOnMessage` / `IRelayService` Map 签名与 `NetworkMessage` 兼容保留（标 `@Deprecated`，未经确认不删除旧接口）。

**验收：** 双向序列化往返、旧消息 fixture、未知类型、缺失字段、错误类型、超限消息及非法身份测试通过；客户端和服务端联机成功。

### 阶段 4：物理与同步（5 天）

涉及：`shared/physics/GamePhysics.java`、`PhysicsEngine.java`、`IPhysicsEngine.java`、`shared/physics/subsystem/`、`shared/entity/GameState.java`、`shared/event/GameEventBus.java`、`client/engine/Predictor.java`、`client/service/StateManager.java`、`server/service/DedicatedService.java`。

- [x] 每会话独立创建物理引擎、事件总线及随机源；生产路径全部移除静态 GamePhysics 依赖；GamePhysics 门面标 `@Deprecated` 兼容保留（按约束删除旧接口需确认）。
- [x] 保留现有物理子系统与执行顺序；注入随机种子，建立确定性回放测试（相同环境、种子、输入与 tick 序列）。
- [x] 固定模拟时间步，渲染独立调度；限制单帧补偿 tick 数，防止积压失控；频率以基线为准。
- [x] 快照包含完整必要状态及 tick 编号，跨线程安全发布；测试快照不会被后续模拟修改。
- [x] 输入增加序列号，权威快照确认已处理输入；客户端恢复权威状态并重放未确认输入。
- [x] 远程玩家按快照时间插值；处理迟到、重复、断线、重连和历史缓存上限。
- [x] 明确 Relay Host 与 Dedicated 的权威规则；Guest 预测不得改变权威世界。

**验收：** 两个会话无状态/事件串扰；固定种子回放一致；预测校正、乱序快照、输入确认及长时间运行测试通过；物理行为与基线一致，差异需说明。

### 阶段 5：表现层与设置（3 天）

涉及：`client/service/Renderer.java`、`IRenderer.java`、`WebSocketClientService.java`、`InputService.java`、`client/controller/SettingsController.java`、`GameController.java`。

- [x] 保留统一 GameRenderer 入口，按实际职责提取 WorldRenderer、PlayerRenderer、EffectRenderer、HUDRenderer、OverlayRenderer、IndicatorRenderer。
- [x] 保持原绘制顺序、坐标变换、GraphicsContext 状态隔离及视觉效果；不为每个小绘制函数建立类。
- [x] 将玩家外观、音效、FPS、预测开关等从网络服务迁入 ClientSettings；提取 SettingsRepository，保持原配置格式及默认值。
- [x] 提取旁观、排行榜及输入映射逻辑；保留 FXML/CSS 兼容性。
- [x] 网络服务仅负责连接、收发、协议和必要连接配置；离线模式不依赖网络获取本地设置。

**验收：** 四种模式 UI、设置保存恢复、音效、FPS、旁观、排行榜及退出行为正常；无新增 FX 线程违规。

### 阶段 6：集成与交付（3 天）

- [x] 执行完整构建、单元测试、协议测试、四模式集成测试。（第 6 节 5 条命令全部 exit 0；Surefire XML 统计全量 129 测试、0 失败/错误/跳过）
- [x] 测试正常网络、50/100/200 ms 延迟（记录是 RTT 还是单向）、抖动、临时断线、重复输入、异常消息及多人退出。（均为 RTT；含 64KB 超限帧策略、错误类型/未知类型不中断连接、重连 token 重放拒绝）
- [x] 检查房间回收、线程/定时器停止、监听器注销、队列和快照缓存上限。
- [x] 对比基线 FPS、tick 耗时、网络流量、内存及同步误差；性能退化需解释并评审。（物理 tick 无退化；包体 +70B / +0.83%；数据见 `docs/REFACTOR_REPORT.md`）
- [x] 更新 README、架构说明（新建 `ARCHITECTURE.md`）、协议说明（`docs/PROTOCOL.md`）、迁移指南（`docs/MIGRATION.md`），并新增 `docs/REFACTOR_REPORT.md`。
- [ ] 删除确认无引用的兼容层。（未执行：按第 1 节“删除旧接口必须单独说明并获得确认”，全部旧接口/类标 `@Deprecated` 兼容保留，待确认清单见 `docs/MIGRATION.md` 第 5 节）
- [x] 检查 Git diff，确保没有提交构建产物、IDE 私有配置、密钥或临时文件。

**验收：** 所有必需测试通过（129/129）；四种模式可用；无未解决 P0 缺陷；文档与实现一致；发布版本号保持 `3.0.0`，升级 `4.0` 待维护者确认（分支名 `refactor/4.0` 为计划建议命名）。

## 5. 类迁移索引

| 现有类 | 建议目标 |
|---|---|
| GameController | UI Controller + GameSession + 旁观逻辑 |
| Renderer | GameRenderer + 专项渲染组件 |
| WebSocketClientService | NetworkClient + ConnectionManager + ClientSettings |
| SettingsController | SettingsController + SettingsRepository |
| StateManager / Predictor | StateStore + StateReconciler + ClientPrediction + InputHistory |
| GameLoopService | FixedStepLoop |
| GamePhysics / PhysicsEngine | GameSimulation + 会话级 PhysicsEngine |
| GameEventBus | 会话级事件总线 |
| GameWebSocketHandler | WebSocketGateway + MessageDispatcher |
| DedicatedService | DedicatedRoom + SimulationRunner |
| RelayService | RelayRoom + RelayRouter |
| RoomManager / SessionManager | RoomRegistry / SessionRegistry（仅在职责确有变化时改名） |
| NetworkMessage | 共享协议 DTO |
| GameConstants | 保留常量；可配置规则按需提取 GameRules |

## 6. 构建与验收命令

在项目根目录执行（需要 JDK 21、Maven 及可获取依赖的环境）：

```bash
java -version
mvn -version
mvn clean verify
mvn -pl shared-core -am test
mvn -pl server -am test
mvn -pl client -am test
# 新协议模块加入根 POM 后：
mvn -pl shared-protocol -am test
```

不得仅凭 Maven 返回成功就认定测试已运行：检查 Surefire 报告中的测试数量、失败、错误及跳过数量。JavaFX 图形运行测试需可用图形环境。启动命令以实际 POM 和 README 为准。

| 验收项 | 通过条件 |
|---|---|
| 构建 | clean verify 成功且测试确实执行 |
| 状态隔离 | 预测、快照、不同会话之间无共享可变实体 |
| 权限 | 伪造玩家 ID、跨房间输入被拒绝 |
| 并发 | 模拟状态仅由指定写入者修改 |
| 兼容 | 四种模式及原有主要玩法通过基线对照 |
| 协议 | 往返、异常输入、兼容策略测试通过 |
| 生命周期 | 退出后资源释放，无重复监听和残留 tick |
| 可维护性 | Controller 和 Renderer 职责清晰；行数仅作为辅助指标 |

## 7. Coding Agent 执行规范

每次只执行用户授权的阶段或子任务。先阅读相关源文件、调用方、测试、POM 和配置，再提交具体变更计划。禁止假定本文建议的新类已经存在。

每次任务按以下顺序：

1. 确认工作区及基线，列出实际受影响文件。
2. 说明现有行为、风险、拟修改接口与兼容策略。
3. 添加能复现问题的测试，再进行最小必要修改。
4. 执行相关模块测试及根项目构建；检查实际测试报告。
5. 检查 diff，记录未验证项；更新本计划的任务状态。
6. 输出阶段报告，等待下一阶段授权。遇到协议不兼容、玩法变化或基线测试失败时停止并说明。

阶段报告模板：

```text
阶段 / 任务：
变更文件：
设计决策及理由：
兼容性影响：
执行命令与实际结果：
测试数量 / 失败 / 跳过：
未验证事项与风险：
回滚方式：
下一步建议：
```

推荐提交粒度：一个缺陷修复或一个可独立验证的迁移步骤。失败时回退该步骤，保留测试与诊断记录；不得擅自覆盖用户未提交的修改。

## 8. 范围与限制

本计划根据上传的 WallRunner 3.0.0 源码及此前静态审查整理，未修改项目源码。当前审查环境缺少 Maven，未实际运行完整构建、测试或联机验证；先前统计约 70 个 `@Test` 方法，实际执行数量以阶段 0 为准。README 引用的 ARCHITECTURE.md 与 WallRunner设计文档.md 未在压缩包中发现。目标版本、独立协议模块、接口命名及工期均为建议，非用户已确认的硬性要求。若项目存在课程设计、UML 或其他外部约束，应在阶段 0 补充确认。
