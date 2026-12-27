# 墙间跑酷 — 联机版 (WallRunner)

**版本**: 3.0.0（版本号升级待维护者确认，见 `docs/MIGRATION.md`） | **Java**: 21 | **架构**: 会话制 C/S 分离 + 强类型协议

---

## 项目简介

《墙间跑酷》是一款主打**竖向攀爬 + 左右横跳**的轻竞技桌面游戏。玩家仅需一个按键（空格 / 点击 / 触摸）即可完成“跳跃换墙”，在双墙之间不断向上攀爬，躲避墙刺与浮动平台，支持单人离线游玩与多人实时联机。

---

## 技术栈

| 层级 | 技术 |
|------|------|
| 共享核心 `shared-core` | Java 21（零框架依赖：实体、物理子系统、不可变快照、会话模拟） |
| 共享协议 `shared-protocol` | Java 21 + Jackson 2.15.2（强类型 DTO、编解码、校验，不依赖领域实体） |
| 服务端 `server` | Spring Boot 3.1.2 + WebSocket + Jackson 2.15.2 |
| 客户端 `client` | JavaFX 21.0.7 + FXML + CSS |
| 构建工具 | Maven 3.9.x（`maven-compiler-plugin` 3.11.0，`maven-surefire-plugin` 3.2.5） |

---

## 快速开始

### 1. 编译与测试
```bash
mvn clean verify
```

### 2. 启动服务端
```bash
cd server
mvn spring-boot:run
```
也可以从项目根目录指定模块启动并覆盖端口：
```bash
mvn -pl server spring-boot:run -Dspring-boot.run.arguments="--server.port=8080"
```
服务端默认监听所有网卡 `ws://0.0.0.0:8080/ws/game`（`server.address` / `server.port` 可在 `server/src/main/resources/application.properties` 或命令行参数覆盖）。

### 3. 启动客户端
```bash
cd client
mvn -U javafx:run
```
> **基线构建修复说明**：原始 POM 将 `javafx-maven-plugin` 版本写为 `0.0.10`，该版本从未发布到 Maven Central（请求返回 HTTP 404），导致基线 `mvn javafx:run` 无法解析插件。现已改为中央仓库实际发布的最高版本 `0.0.8`（JavaFX 运行时版本仍为 `21.0.7`，未升级任何运行时依赖）。若本地曾失败缓存，请加 `-U` 强制更新。
> 若直接写 `mvn org.openjfx:javafx-maven-plugin:0.0.8:run` 完整目标名亦可运行。

客户端默认连接 `localhost:8080`，可在游戏内“游戏设置”面板修改服务器 IP、端口、昵称、颜色、FPS 显示、音效开关、预测开关并持久化保存。

---

## 游戏模式与权威职责

| 模式 | 说明 | 权威模拟 | 非权威客户端职责 |
|------|------|---------|-----------------|
| **单人模式 (Single)** | 离线本地游戏，无需网络 | 本地客户端 `SinglePlayerSession` | 无 |
| **公共服务器 (Dedicated)** | 服务端运行权威物理（默认 8ms tick，16ms 广播 STATE） | 服务端 `DedicatedRoom` / `GameSimulation` | 本地输入预测、按 `inputAcks` 恢复权威并重放未确认输入、远端玩家插值 |
| **创建房间 (Relay Host)** | 房主客户端运行权威物理，通过服务端转发快照与输入 | 房主客户端 `RelayHostSession` | 房主发布带 tick 与确认序列号的权威快照，消费访客输入队列 |
| **加入房间 (Relay Guest)** | 加入房主房间，接收房主广播的权威 STATE | 房主客户端 | 本地输入预测、恢复重放、远端插值；绝不推进权威世界 |

---

## 操作

| 操作 | 按键 |
|------|------|
| 跳跃 | 空格键 / 鼠标点击 / 触摸 |
| 暂停 / 恢复 | ESC 或 P（或点击右上角“暂停”按钮） |
| 全屏切换 | F11 |
| 旁观切换 | 死亡后按跳跃键 |

---

## 项目结构

```
wall-runner/
├── shared-core/       # 零框架依赖核心
│   └── src/main/java/com/wallrunner/shared/
│       ├── entity/    # Player, Obstacle, Collectible, GameState, GameStateCopier（深拷贝）
│       ├── physics/   # PhysicsEngine 及子系统（实例化、可注入 Random）；GamePhysics 为 @Deprecated 兼容门面
│       ├── constants/ # GameConstants
│       ├── event/     # GameEventBus（实例化、支持注销、可 close）
│       ├── command/   # GameCommand（带序列号）
│       ├── snapshot/  # GameSnapshot / PlayerSnapshot 等深度不可变快照
│       └── session/   # GameSimulation（写线程绑定、固定步长、有界队列、输入确认）
├── shared-protocol/   # 强类型协议（仅依赖 Jackson）
│   └── src/main/java/com/wallrunner/protocol/
│       ├── message/   # 13 种协议消息 record DTO
│       └── ...        # ProtocolCodec, ProtocolValidator, ProtocolVersion, MessageType, ProtocolLimits
├── server/            # Spring Boot WebSocket 服务端
│   └── src/main/java/com/wallrunner/server/
│       ├── handler/   # GameWebSocketHandler（强类型路由与权限校验）
│       ├── service/   # DedicatedService, DedicatedRoom, SimulationRunner, RelayService, RoomManager, SessionManager
│       ├── ws/        # WebSocketSender（按会话同步发送）
│       └── config/    # WebSocketConfig（消息大小限制生效、映射注册）
└── client/            # JavaFX 桌面客户端
    └── src/main/java/com/wallrunner/client/
        ├── controller/ # GameController（prototype，薄控制器）、MenuController、SettingsController
        ├── session/    # GameSession、Single/Dedicated/RelayHost/RelayGuest 会话、重放校正、远端插值
        ├── render/     # World/Player/Effect/HUD/Overlay/Indicator 专项渲染器
        ├── service/    # GameRenderer（统一入口）、WebSocketClientService、GameLoopService（FixedStepLoop）、InputService
        └── settings/   # ClientSettings、SettingsRepository、PreferencesSettingsRepository
```

---

## 核心特性

- **会话制权威模型**：只有权威方（Single 客户端 / Dedicated 服务端 / Relay Host 房主）推进 `GameSimulation`；非权威客户端只做输入预测、确认恢复重放与远端插值。
- **模拟线程唯一写入者**：所有网络输入与状态变更先进入有界队列，由模拟写线程消费；跨边界只传深度不可变的 `GameSnapshot`。
- **安全连接身份与断线重连**：`playerId` 绑定真实 WebSocket 连接；支持基于一次性轮换 `resumeToken`（服务端仅存 SHA-256）的 120 秒断线重连，防重放与冒用。
- **橡皮筋摄像机与旁观**：每位玩家独立平滑跟随镜头（插值系数 0.1），死亡后自动切换最靠前存活玩家观战。
- **玩家碰撞与生命系统**：跳跃撞击非跳跃玩家触发击退、旋转与无敌闪烁；初始 3 条命，生命归零淘汰。
- **自定义外观与设置持久化**：8 组预设颜色、服务器自动分配不重复颜色；设置统一经 `SettingsRepository` 读写。
- **跨设备联机**：服务端绑定 `0.0.0.0`，支持局域网 / 公网（需自行做端口转发或反向代理）。

---

## 测试与验收

```bash
mvn -B clean verify                  # 全量构建与测试（当前 129 个测试）
mvn -B -pl shared-core -am test
mvn -B -pl server -am test
mvn -B -pl client -am test
mvn -B -pl shared-protocol -am test
```

测试包含协议 fixture 往返、权限与安全集成、四模式回环、弱网（50/100/200ms RTT、抖动、重复、断线重连）仿真、渲染像素基线对照、UI 生命周期与设置持久化测试。图形测试需要可用显示环境（无桌面环境可使用 `xvfb-run` 或 `DISPLAY` 指向 X 服务）。

## 设计文档

- 架构说明：`ARCHITECTURE.md`
- 协议规范与版本兼容：`docs/PROTOCOL.md`
- 迁移指南、行为差异与回滚：`docs/MIGRATION.md`
- 基线测量与复现记录：`docs/BASELINE.md`
- 分阶段执行报告与性能对比：`docs/REFACTOR_REPORT.md`
- 实施计划与勾选状态：`REFACTOR_PLAN.md`
