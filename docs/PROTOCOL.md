# WallRunner 传输协议说明（版本 1）

## 1. 范围与兼容原则

- 传输：WebSocket 文本帧（UTF-8），路径 `ws://<host>:<port>/ws/game`；默认 `8080`。
- 编码：Jackson 显式白名单类型映射（`shared-protocol` 模块，`com.wallrunner.protocol.ProtocolCodec`）。
- 协议版本：常量 `ProtocolVersion.VERSION = 1`。消息可携带 `"version": 1`；未携带按版本 1 处理；其他数值版本返回 `error`。
- **兼容承诺**：所有 3.0.0 的 `type` 小写字符串与字段名/类型保持不变；新增字段全部可选，旧客户端/旧服务端可忽略。
- `state` 消息的 `payload` 仍为 `GameState` JSON 字符串（不是领域实体直接嵌套的对象图；客户端收到后转换快照）。兼容解码同时接受对象 `payload` 并归一化为字符串。
- 旧 `server/dto/NetworkMessage.java` 未删除，标记 `@Deprecated` 保留给外部源码兼容；实际网关不再使用它。
- 不支持也不启用 Jackson 默认类型（`@class`/任意 Java 类名反序列化）；未注册的 `type` 一律拒绝。

## 2. 消息清单

### 客户端 → 服务端

| type | 必填字段 | 可选字段（默认值） | 权限与处理 |
|---|---|---|---|
| `mode_select` | `type`, `mode` (`dedicated` 或 `relay`) | `name` (`"玩家"`, ≤64), `clientId` (仅元数据, ≤128), `role` (relay 必填 `create`/`join`), `roomId` (join 必填, ≤64, `[A-Za-z0-9-]`), `fillColor`/`strokeColor` (成对 `#RRGGBB`), `resumePlayerId`+`resumeToken`（成对可选，重连凭证） | 一个 WS 连接同一时刻只能绑定一个房间；重复 `mode_select` 拒绝。玩家身份绑定为 `session.getId()`，忽略 `clientId` 作为身份。 |
| `input` | `type`, `action` (`jump`/`start`/`pause`/`resume`/`respawn`) | `playerId`（若提供必须与绑定身份一致）, `sequence` (≥0), `roomId`（若提供必须与绑定房间一致）, `timestamp` (≥0) | 必须已加入房间且玩家未标记离线；跨房间、伪造 `playerId` 拒绝并回 `error`。Dedicated 进入有界队列；Relay 非房主转发房主并写入权威 `playerId`，房主输入本地处理。 |
| `state` | `type`, `payload`（GameState JSON 字符串，或兼容对象） | `tick` (≥0), `inputAcks` (map, ≤64 项), `roomId` | 仅 Relay 房主（`roomHosts[roomId] == session.id`）可发布；其余发送者拒绝且不转发。 |
| `ping` | `type` | `clientId`, `playerId`, `roomId`, `timestamp` | 若会话已绑定，仅刷新绑定玩家的心跳时间/在线状态；始终向当前发送会话回 `{"type":"pong"}`。 |
| `pong` | `type` | `playerId`, `roomId`, `timestamp` | 会话必须已绑定；仅更新绑定玩家 `pingAcknowledged/lastPingTime`。伪造他人字段拒绝。 |
| `disconnect` | `type` | `playerId`, `roomId`, `timestamp` | 会话必须已绑定；仅让绑定玩家离开当前绑定房间，清理绑定；若房主离开则触发房间关闭清理。 |

### 服务端 / 房主 → 客户端

| type | 主要字段 | 说明 |
|---|---|---|
| `mode_confirmed` | `mode="dedicated"`, `roomId`（新增可选）, `playerId`, `fillColor`, `strokeColor` | 加入公共服务器确认；`playerId` 为连接绑定身份。 |
| `room_created` | `roomId`, `playerId`（新增可选）, `fillColor`, `strokeColor` | 建房成功；旧 fixture 无 `playerId` 时客户端兼容回退 `clientId`，新服务端总是返回绑定 `playerId`。 |
| `joined_room` | `roomId`, `playerId`, `fillColor`, `strokeColor` | 加入 Relay 房间确认。 |
| `player_joined` | `playerId`, `name`, `fillColor`, `strokeColor` | 广播给除新加入者外的同房间成员；房主据此向本地权威世界排队加入玩家。 |
| `player_left` | `playerId` | 会话关闭离开且房间仍存在时广播给剩余成员；客户端/房主标记离线。 |
| `room_closed` | `roomId` | 房主离开时发送给剩余房间成员，并清理这些会话的房间绑定。 |
| `state` | `payload` (JSON 字符串), `tick`（可选）, `inputAcks`（可选）, `roomId`（可选） | Dedicated 每 `dedicated.broadcast-every-ticks`（默认 2）个 8ms tick 广播一次；Relay 房主按本地固定步发布。 |
| `ping` | `playerId`, `roomId`, `timestamp` | 服务端心跳超时请求（当前实现向房间在线会话发送，客户端回 `pong`，状态归属只按会话身份处理）。 |
| `pong` | （仅 `type`） | 对客户端 `ping` 的即时响应。 |
| `error` | `message` (≤512 字符) | 非法格式、未知类型、字段错误、超限、权限/身份/跨房间拒绝时返回给发送者；单条非法消息默认不直接踢掉 TCP 连接。 |

## 3. 安全与限额

| 限制项 | 上限 |
|---|---|
| 外层 WebSocket 文本缓冲 / 解码最大字符数 | 65,536（`WebSocketConfig` 通过 `ServletServerContainerFactoryBean` 显式应用，不再只停留在 properties） |
| JSON 嵌套深度 / 单个字符串 token / 数字 token | 64 层 / 65,536 字符 / 32 字符 |
| 标量类型强转 | 禁用 `ALLOW_COERCION_OF_SCALARS`（如 `action:123`、`sequence:"12"` 拒绝） |
| 消息 type 长度 | 40，且必须在 13 个枚举白名单内 |
| `playerId` / `clientId` / `roomId` 最大长度 | 128 / 128 / 64 |
| `GameState.players` / `obstacles` / `collectibles` / `activeEffects` | ≤64 / ≤1000 / ≤256 / ≤128 |
| 单玩家 `effects` / `skills` / `state.inputAcks` | ≤64 / ≤64 / ≤64 |
| 客户端分片重组缓冲 | 超过 65,536 字符立即清空并 `abort()` 连接，防止无界内存增长 |

## 4. 新增的可选字段汇总（非破坏兼容）

1. `input.sequence`：客户端单调递增输入序号；服务端确认后通过 `state.inputAcks` 返回，用于去重和客户端未确认输入重放。
2. `state.tick`：权威状态单调 tick，客户端拒绝迟到/重复 tick。
3. `state.inputAcks`：`playerId -> 已处理最大输入序号` 的不可变映射快照。
4. `room_created.playerId` 与 `mode_confirmed.roomId`：补齐客户端身份与房间上下文，旧代码用 `contains`/可选读取时完全兼容。
5. `version`：可选协议版本标记。
6. `resumePlayerId` / `resumeToken`（请求）与 `resumeToken`（确认响应）：可选重连凭证，不破坏旧客户端字段。服务端只存凭证的 SHA-256 哈希，TTL 120 秒；每次成功加入/重连轮换新 token，旧 token 立即失效。仅当目标玩家处于离线状态（无其他在线 WS 会话占用）且哈希匹配时允许绑定回原 `playerId`，否则拒绝。显式 `disconnect` 消息会吊销 token；普通 socket 意外关闭保留 120 秒重连窗口。

## 5. 权威模拟、序列确认与重连语义

- Dedicated 所有状态写入（加入、重连恢复、输入、暂停、心跳超时、离线标记与 120s 离线实体回收）通过任务/命令队列进入 `GameSimulation`，仅由模拟写线程在 `tick` 中执行；`getGameState()` 返回深拷贝副本。
- 客户端输入携带 `sequence`；服务端在模拟线程消费后记录 `playerId -> 最大已处理序列号` 并放入 `state.inputAcks` 广播。重复/迟到序列号在模拟端去重。
- 客户端 `StateReconciler` 收到新权威快照时恢复权威世界、删除 `sequence <= ack` 的历史，重放剩余未确认 `jump` 命令；对端不提供 ack 时保守清空历史。远端玩家位置按 `SnapshotInterpolator` 在 50ms 插值延迟下平滑插值（默认上限 30 条历史）。
- 重连或房间切换时客户端调用 `resetAuthoritativeHistory()` 清空旧插值缓冲与输入历史，允许接受新的 tick 序列；`reset` 调用之后到达的新快照不会被延迟清理误删。

