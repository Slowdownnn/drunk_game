# Tipsy Engine（微醺引擎）开发规范说明

> 版本：`v1.3.0`（同步引擎代码 `v0.5.0`）  
> 适用范围：`tipsy-engine` 服务端核心引擎、小游戏插件、天灾/道具扩展、H5 前端通信协议及测试验收  
> 核心目标：打造一个**低门槛、高节目效果、插件化易扩展、酒桌弱网场景下高可用**的聚会游戏后端引擎。

---

## 1. 项目定位与核心设计原则

`tipsy-engine` 是一个面向线下酒桌聚会场景的**可插拔聚会游戏引擎（Party Roguelike Engine）**。与传统重前端联网游戏不同，本服务定位为**“赛博荷官 + 气氛组引擎”**。

### 1.1 四大架构铁律

1. **Offline-First（线下互动优先原则）**
   - 手机只是**看底牌、秘密投票、按按钮、触发震动**的工具，80% 的交流、吹牛、眼神试探必须留在线下酒桌。
   - **单局规则 30 秒内可口头讲清**，前端交互控制在 1～2 个主操作按钮，禁止复杂表单、多级菜单与长文本阅读。
   - **免注册扫码即玩**：输入外号即可加入，靠浏览器本地持久化 Token 维持身份。

2. **Room Actor 单线程串行模型（并发安全基石）**
   - 每个房间（`Room`）是一个独立的状态机单元，所有玩家动作、定时 Tick、道具触发、掉线事件必须投递至该房间专属的串行队列按序执行。
   - 严禁多线程直接争抢修改房间状态，从根源消灭并发写冲突、重复结算与死锁。

3. **State Projection 视角隔离（防偷窥原则）**
   - 房间内部持有完整的“上帝视角状态”，但**绝对禁止**将完整状态直接序列化广播给客户端。
   - 每次推送前，必须根据接收者角色（`PLAYER(id)` 或 `DISPLAY` 桌面公屏）投影出裁剪后的独立视图：
     - 玩家视图：仅包含公共信息 + 仅自己可见的私密数据（手牌、骰子点数、暗线任务）。
     - 公屏视图（`DISPLAY`）：仅包含公共状态、倒计时、动画指令、亮牌结果，绝不含任何未公开底牌。

4. **正交组合与统一惩罚拦截管道（`N × M × K` 扩展原则）**
   - 小游戏（`N`）、全局天灾/规则修正（`M`）、玩家道具卡（`K`）和潜伏暗线任务彼此解耦。
   - 任何小游戏或暗线**不得自行直接扣除玩家“酒杯数”或写死惩罚效果**，必须统一产出 `DrinkPenaltyEvent`，交由引擎的惩罚拦截管道依次处理。

---

## 2. 技术栈与运行环境规范

### 2.1 后端核心栈

| 组件 | 选型标准 | 说明与兼容备注 |
| :--- | :--- | :--- |
| **JDK** | **Java 21 LTS**（推荐） | 充分利用 `record`、`sealed interface`、`switch` 模式匹配及虚拟线程；若部署环境受限，最低兼容 **Java 17 LTS**（需降级部分模式匹配语法，禁止使用预览特性）。 |
| **框架** | **Spring Boot 3.4.x** | 成熟稳定、生态完善，内置嵌入式 Tomcat。 |
| **构建工具** | **Maven 3.9+** | 标准 `pom.xml` 管理依赖，打包为单体可执行 Fat JAR，支持笔记本/轻量云服务器一键启动。 |
| **实时通信** | **Spring WebSocket（原生 TextWebSocketHandler）+ HTTP 微同步双通道** | 不引入 STOMP/SockJS 等重协议，直接使用轻量级 JSON 信封协议，并辅以 `/sync`、`/dispatch`、`/away` HTTP 兜底通道，保障移动端弱网与切后台恢复体验。 |
| **序列化** | **Jackson** | 统一开启 `JavaTimeModule`，禁止暴露内部实体直接序列化；所有协议 DTO 使用 `record`。 |
| **持久化** | **活跃状态全内存 + 嵌入式 H2 / SQLite** | 活跃房间全内存运行保证毫秒级响应；自定义题库（如真心话/盲投题库）、房间散场战报归档落盘至本地文件库，零外部中间件依赖即可运行（后续可平滑切换 PostgreSQL/MySQL）。 |
| **前端交付** | **Spring Boot 静态资源托管 H5** | 单体内置轻量 H5（移动端手柄视图 + 桌面横屏 `DISPLAY` 公屏视图），扫码即开，无需 App 审核与更新等待。 |

### 2.2 局域网与公网部署约定

- 支持本地局域网热点模式（聚会无网/信号差时笔记本直开热点，生成局域网 IP 二维码）。
- 服务端默认监听 `0.0.0.0:8080`，提供 `/healthz` 健康检查端点与二维码房间入口 `/r/{roomCode}`。

---

## 3. 目录与模块依赖规范

### 3.1 标准包结构

```text
com.tipsy.engine
├── TipsyEngineApplication.java
├── config/                     # Spring 配置、WebSocket 路由、Clock/Jackson Bean、全局线程池
├── transport/                  # 接入层：REST 控制器（建房/二维码/题库）与 WebSocket 会话管理
│   ├── ws/                     # WebSocketHandler、SessionRegistry、心跳与协议信封编解码
│   └── dto/                    # 通信协议 DTO（C2S / S2C 信封与载荷）
├── room/                       # 房间引擎核心：RoomActor、状态机、玩家连接与宽限期管理
├── pipeline/                   # 统一惩罚拦截管道（DrinkPenaltyEvent、响应窗口、执行器）
├── spi/                        # 引擎对外扩展契约（纯接口与不可变值对象，插件唯一允许依赖的领域契约）
├── plugin/                     # 所有可插拔玩法实现（按类型分包，互相物理隔离）
│   ├── game/                   # 主舞台小游戏（如 blindtimer, greedycup, bombpass, shadyvote）
│   ├── modifier/               # 全局天灾/规则修正（如 double_penalty, splash_left, forbidden_word）
│   ├── item/                   # 玩家道具卡（如 reflect_shield, drag_buddy, double_up）
│   └── quest/                  # 贯穿全场的潜伏暗线任务（SideQuest）
├── playlist/                   # 串烧编排器：按人数/尺度标签自动组局与节奏切换
├── report/                     # 战报统计监听器与散场战报生成、历史归档存储
└── common/                     # 错误码枚举、MDC 工具、统一业务异常
```

### 3.2 模块依赖铁律（Code Review 必查项）

1. **`plugin/*` 严格隔离**：
   - `plugin/game`、`plugin/modifier`、`plugin/item`、`plugin/quest` **仅允许依赖** `spi`、`pipeline`（事件对象）及 `common`。
   - **禁止插件之间互相 `import`**：例如 `GreedyCupGame` 绝不能直接引用 `ReflectShieldItem` 或 `DoublePenaltyModifier`。
2. **`room` 不得写死业务分支**：
   - `room` 层只能通过 `spi` 接口和注解元数据调度游戏与道具，严禁出现 `if ("greedy_cup".equals(gameId))` 类硬编码。
3. **`transport` 不得包含游戏逻辑**：
   - WebSocket 处理器只负责验参、身份绑定、反序列化，并将指令封装成内部命令投递到 `RoomActor`，严禁在网络层直接计算胜负或修改玩家手牌。
4. **单向依赖树**：
   ```text
   transport ──▶ room ──▶ pipeline ──▶ spi
                  │                     ▲
                  └──▶ playlist ────────┤
                  └──▶ report ──────────┤
                       plugin/* ────────┘
   ```

---

## 4. 核心 SPI 与插件开发 SOP

### 4.1 核心 SPI 接口与契约草案

> 以下为 `com.tipsy.engine.spi` 包下的核心契约设计准则，实际编码时应严格保持不可变输入与事件驱动输出。

#### （1）小游戏元数据注解 `@GameMeta` 与主接口 `MiniGame`

```java
package com.tipsy.engine.spi;

import java.lang.annotation.*;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface GameMeta {
    String id();                         // 全局唯一标识，如 "blind_777"
    String name();                       // 展示名，如 "盲测 7.77 秒"
    String shortRule();                  // 一句话规则（<= 40字，酒桌扫一眼即懂）
    int minPlayers() default 2;
    int maxPlayers() default 12;
    PaceTag pace();                      // FAST_WARMUP | LIGHT_STRATEGY | SOCIAL_ROAST | TEAM_BATTLE
    IntensityLevel intensity() default IntensityLevel.NORMAL; // MILD | NORMAL | WILD
    boolean supportsDisplay() default true; // 是否支持桌面公屏独立动画视图
}
```

```java
package com.tipsy.engine.spi;

import java.time.Instant;
import java.util.List;

public interface MiniGame<S> {

    /**
     * 初始化本局游戏状态
     */
    GameStepResult<S> onStart(GameContext ctx, List<PlayerRef> players, Instant now);

    /**
     * 处理玩家动作（由 RoomActor 串行调用）
     */
    GameStepResult<S> onAction(S state, GameContext ctx, PlayerAction action, Instant now);

    /**
     * 定时驱动（倒计时结束、定时炸弹引爆、阶段自动推进）
     */
    default GameStepResult<S> onTick(S state, GameContext ctx, Instant now) {
        return GameStepResult.unchanged(state);
    }

    /**
     * 玩家掉线超时或主动退出时的处理（如自动弃权、移交炸弹）
     */
    default GameStepResult<S> onPlayerLeft(S state, GameContext ctx, String playerId, Instant now) {
        return GameStepResult.unchanged(state);
    }

    /**
     * 玩家活跃状态变更钩子（如切后台暂离 AWAY / 异常断线 OFFLINE -> activelyOnline=false；切回前台 -> activelyOnline=true）。
     * 回合制或投票类游戏可据此启动 20 秒暂离倒计时自动跳过，或在回到前台时恢复正常回合计时。
     */
    default GameStepResult<S> onPlayerPresenceChanged(
            S state, GameContext ctx, String playerId, boolean activelyOnline, Instant now) {
        return GameStepResult.unchanged(state);
    }

    /** 房主局内控场能力声明：是否支持【跳过当前人】、【换一题】、【提前推进阶段】，以及指定玩家是否属于本局参战名单（用于中途入座围观态）。 */
    default boolean supportsSkipTurn() { return false; }
    default boolean supportsRerollPrompt() { return false; }
    default boolean supportsAdvancePhase(S state) { return false; }
    default boolean isParticipant(S state, String playerId) { return true; }

    /** 房主局内快捷控场：跳过当前回合/传出炸弹、换新题重置计时，或提前推进至下一阶段。 */
    default GameStepResult<S> onHostSkipTurn(S state, GameContext ctx, Instant now) {
        return GameStepResult.unchanged(state);
    }
    default GameStepResult<S> onHostRerollPrompt(S state, GameContext ctx, Instant now) {
        return GameStepResult.unchanged(state);
    }
    default GameStepResult<S> onHostAdvancePhase(S state, GameContext ctx, Instant now) {
        return GameStepResult.unchanged(state);
    }

    /**
     * 视角隔离：构建指定玩家可见的视图数据（绝对不可含他人私密状态）
     */
    Object buildPlayerView(S state, String viewerPlayerId);

    /**
     * 视角隔离：构建桌面公屏（DISPLAY）可见的公共视图
     */
    Object buildScreenView(S state);
}
```

#### （2）统一惩罚事件 `DrinkPenaltyEvent`

```java
package com.tipsy.engine.pipeline;

import java.util.Map;

/**
 * 所有小游戏、暗线、举报统一产出的惩罚事件，交由惩罚管道拦截与结算。
 */
public record DrinkPenaltyEvent(
    String eventId,
    String sourceType,       // "GAME" | "QUEST" | "REPORT" | "SYSTEM"
    String sourceId,         // 如 "blind_777"
    String targetPlayerId,   // 受罚玩家
    String causedByPlayerId, // 触发者/对手（可为 null，用于反射盾反弹目标参考）
    double baseUnits,        // 基础罚酒量（统一单位：1.0 = 1杯，0.5 = 半杯）
    String reason,           // 播报文案，如 "手抖按出 11.42 秒，全场最离谱"
    boolean interceptable,   // 是否允许天灾/道具拦截（如反伤扣血不可无限套娃时可设为 false）
    Map<String, Object> ext
) {}
```

#### （3）天灾拦截器 `ModifierHook`、道具卡 `ItemCard` 与暗线 `SideQuest`

```java
package com.tipsy.engine.spi;

import com.tipsy.engine.pipeline.DrinkPenaltyEvent;
import com.tipsy.engine.pipeline.PenaltyPlan;

public interface ModifierHook {
    String id();
    String name();
    String announcement(); // 降临时的公屏播报

    /**
     * 拦截并改写惩罚计划（如惩罚翻倍、左侧玩家连坐半杯）
     */
    PenaltyPlan onPenalty(PenaltyPlan plan, RoomSnapshot snapshot);
}

public interface ItemCard {
    String id();
    String name();
    String description();
    ItemTiming timing(); // IN_PENALTY_WINDOW（响应惩罚窗口）| PROACTIVE（局间主动打出）

    /**
     * 使用道具后对当前惩罚计划或房间产生的效果
     */
    PenaltyPlan applyOnPenalty(PenaltyPlan plan, String holderId, String targetId, RoomSnapshot snapshot);
}

public interface SideQuest {
    String id();
    String descriptionTemplate(); // 如 "15分钟内让 {targetName} 说出“真的假的”"
    int minPlayers();
    double successRewardUnits(); // 暗线成功时其余人的惩罚量
    double caughtPenaltyUnits(); // 被抓包时的自罚量
}
```

### 4.2 统一惩罚拦截管道执行流

每当小游戏结算或暗线举报产出 `DrinkPenaltyEvent` 时，必须走以下标准状态流：

```text
[小游戏 / 暗线] 产出 List<DrinkPenaltyEvent>
        │
        ▼
[1. 全局天灾拦截阶段 (ModifierHook Chain)]
   - 依优先级执行当前激活的天灾（如：翻倍卡、连坐法则）
   - 生成初始 PenaltyPlan（可能已包含多名连坐受罚者）
        │
        ▼
[2. 玩家道具响应窗口 (Penalty Response Window, 默认 5 秒)]
   - 若事件允许拦截 (interceptable=true) 且受罚者持有可响应道具（如“反射盾”“拉垫背”）
   - 房间进入 PENALTY_WINDOW 子状态，向受罚者推送可用道具按钮，向公屏推送“等待 XXX 反应（5s）”
   - 玩家点击使用道具 -> 校验合法性 -> 修改 PenaltyPlan（例如转移目标或新增陪喝）-> 立即结束或刷新窗口
   - 超时未响应 -> 自动进入下一阶段
        │
        ▼
[3. 最终执行与多端广播]
   - 锁定最终 PenaltyPlan，向全员及公屏广播 PENALTY_FINALIZED（附带完整因果链，如：“张三原罚1杯 -> 天灾翻倍变2杯 -> 张三打出【反射盾】反弹给李四！”）
        │
        ▼
[4. 战报监听器归档]
   - ReportCollector 累加每人总饮酒单位、反射次数、背锅次数等指标
```

### 4.3 新增小游戏标准 SOP（5 步清单）

新增任何小游戏时，开发者只需按以下 5 步操作，无需修改 `room` 核心代码：

1. **建包建类**：在 `com.tipsy.engine.plugin.game.<game_id>` 下创建游戏状态 `record`（不可变）及实现 `MiniGame<S>` 的 Spring `@Component` 类。
2. **标注元数据**：在类上添加 `@GameMeta`，准确填写 `id`、`minPlayers/maxPlayers`、`pace` 与 40 字以内白话规则。
3. **实现纯粹状态转换**：实现 `onStart` / `onAction` / `onTick` / `onPlayerLeft`（回合制或投票类玩法同时按需实现 `onPlayerPresenceChanged` 处理 `AWAY` 暂离 20 秒防卡死），**严禁依赖系统当前时间 `Instant.now()`**，必须使用入参 `Instant now`；结算时只返回 `DrinkPenaltyEvent` 列表。
4. **实现双视角裁剪**：分别编写 `buildPlayerView` 与 `buildScreenView`，确保私密信息不泄露到公屏或其他玩家 DTO 中。
5. **补齐前端面板与单元测试**：在 H5 前端注册对应 `gameId` 的渲染组件（控制按钮 + 公屏展示），并按第 8 章要求通过至少 5 类单元测试。

### 4.4 新增道具卡 / 天灾 / 暗线 SOP

- **道具卡**：在 `plugin/item` 实现 `ItemCard` 并标记 `@Component`，声明 `ItemTiming`；若需要指定目标玩家（如“拉垫背”），在前端弹出当前在线玩家选择器并随 `USE_ITEM` 传入 `targetPlayerId`。
- **全局天灾**：在 `plugin/modifier` 实现 `ModifierHook`，定义触发权重、持续局数（默认 2 局）与降临播报文案；**禁止修改单局游戏内部规则状态以外的数据**，应通过拦截管道或公开事件通知。
- **暗线任务**：可在 `plugin/quest` 通过代码扩展或直接维护 JSON 题库配置，必须声明最低人数要求及“防尴尬尺度分级”。

---

## 5. WebSocket 通信协议与断线重连规范

### 5.1 统一 JSON 消息信封

所有 WebSocket 文本帧必须采用统一信封结构，禁止裸发字符串或无结构数组。

**客户端到服务端（C2S）：**
```json
{
  "type": "GAME_ACTION",
  "reqId": "c-8f3a12",
  "phaseVersion": 14,
  "clientTime": 1765355000123,
  "payload": {
    "actionType": "TAP_RELEASE",
    "elapsedMs": 7750
  }
}
```

**服务端到客户端（S2C）：**
```json
{
  "type": "STATE_SNAPSHOT",
  "reqId": "c-8f3a12",
  "seq": 108,
  "phaseVersion": 15,
  "serverTime": 1765355000200,
  "payload": {
    "roomStatus": "IN_GAME",
    "gameId": "blind_777",
    "view": { }
  }
}
```

| 字段 | 方向 | 说明 |
| :--- | :--- | :--- |
| `type` | 双向 | 消息类型枚举，见 5.2 节。 |
| `reqId` | 双向 | 客户端生成的请求唯一 ID；服务端响应对应结果或 `ERROR` 时原样回传，用于幂等去重与前端 loading 状态消除。 |
| `seq` | S2C | 房间内单调递增的状态推送序号；客户端若发现 `seq` 跳跃过大或漏帧，可触发主动重拉快照。 |
| `phaseVersion` | 双向 | 当前房间/局内阶段版本号。客户端发动作时必须携带当前已知的 `phaseVersion`，防止网络延迟导致上一局的迟到点击误触下一局按钮。 |
| `serverTime` | S2C | 服务端权威 Epoch 毫秒时间戳。 |
| `payload` | 双向 | 具体业务载荷对象。 |

### 5.2 核心事件类型表

| 事件 `type` | 方向 | 触发时机与核心职责 |
| :--- | :--- | :--- |
| `JOIN` | C2S | 首次扫码入房，携带 `roomCode`、`nickname`、`role`（`PLAYER` / `DISPLAY`）。 |
| `RECONNECT` | C2S | 断线或切回前台重连，携带 `roomCode`、`playerToken`。 |
| `AWAY` | C2S | 手机切后台/锁屏前主动发送，声明进入 `AWAY` 暂离态并优雅断开长连接（WS 未就绪时回退至 `POST /api/rooms/{roomCode}/away` keepalive 上报）。 |
| `PING` / `PONG` | 双向 | 每 10 秒客户端发 `PING`（带 `clientTime`），服务端回 `PONG`（带 `serverTime`），用于保活与时钟偏差估算。 |
| `ROOM_COMMAND` | C2S | 房主控制指令：开始串烧、切下一个游戏、踢出掉线玩家、移交房主（`TRANSFER_HOST`）、局内跳过当前人（`SKIP_CURRENT_TURN`）、局内换一题（`REROLL_PROMPT`）、局内提前推进阶段（`ADVANCE_PHASE`）、结束本局、开启/关闭天灾。 |
| `RENAME` | C2S | 玩家在大厅或局间（`LOBBY` / `SUMMARY`）修改自己的昵称，同步更新成员列表与战报账本。 |
| `GAME_ACTION` | C2S | 局内玩家操作，透传给当前 `MiniGame.onAction`。 |
| `USE_ITEM` | C2S | 玩家在惩罚窗口或局间使用手牌道具，携带 `itemInstanceId` 与可选 `targetPlayerId`。 |
| `REPORT_QUEST` | C2S | 玩家发起【拍案举报】怀疑某人正在做暗线任务，或提交暗线完成声明。 |
| `STATE_SNAPSHOT` | S2C | 全量视角裁剪快照（进房、重连、状态阶段变更时下发）。 |
| `PENALTY_WINDOW` | S2C | 进入惩罚道具响应倒计时，包含受罚人、基础杯数、天灾加成、剩余秒数与可用道具。 |
| `PENALTY_FINALIZED` | S2C | 最终惩罚落地结果与完整因果链，触发公屏/手机动画与震动提示。 |
| `TOAST` | S2C | 轻量全局提示（如“天灾【连坐法则】已生效！”“有人发起了举报！”）。 |
| `ERROR` | S2C | 业务拒绝或系统提示，附带标准 `code`、`message` 与 `reqId`。 |

> **HTTP 微同步兜底端点**（均通过 `X-Player-Token` 鉴权）：
> - `GET /api/rooms/{roomCode}/sync?sinceSeq={seq}`：前台恢复或弱网兜底按需拉取增量/全量 `STATE_SNAPSHOT`，同时刷新玩家活跃状态（`AWAY/OFFLINE -> ONLINE`）。
> - `POST /api/rooms/{roomCode}/dispatch`：WS 暂不可用时的动作指令兜底投递通道，与 WS 共用 `RoomActor` 串行队列和 `reqId` 幂等校验。
> - `POST /api/rooms/{roomCode}/away`：页面切后台且 WS 未处于 `OPEN` 状态时的 `keepalive` 暂离上报兜底。

### 5.3 匿名身份、三态在线管理、断线重连与时钟规范

1. **匿名 Token 机制**：
   - 玩家首次 `JOIN` 成功后，服务端签发随机高熵 `playerToken` 并在 `JOIN_ACK` 返回；
   - 前端将 `(roomCode, playerToken, nickname)` 写入当前标签页 `sessionStorage`（兼顾单机多标签页联机调试互不顶号）；
   - 酒桌场景下用户锁屏、切微信回消息后回到浏览器，前端立即通过 HTTP `/sync` 追齐最新画面并重建 WS `RECONNECT`，服务端将新 `WebSocketSession` 绑定到原 `Player` 对象，**不丢失当前手牌、道具与积分**。
2. **三态在线模型（`ONLINE` / `AWAY` / `OFFLINE`）与分阶段宽限期**：
   - **`ONLINE`（活跃在线）**：页面位于前台，正常接收 WS 实时推送并参与所有回合、惩罚道具窗口与投票等待。
   - **`AWAY`（切后台暂离）**：前端仅监听 `visibilitychange === 'hidden'`（不因桌面分屏 `blur` 误触发），立即取消在途轮询、暂停本地计时器与动画、发送 `AWAY` 后以关闭码 `1000` 主动关闭 WS（WS 未开时走 `fetch(..., { keepalive: true })` 上报 `/away`），零空转消耗；服务端停止向其推送高频帧，且不卡住 `PENALTY_WINDOW` 道具窗口、`QUEST_VERIFICATION` 公投及《缺德盲投》结算，但保持其“在座（seated）”资格（仍可作为道具、暗线举报、下一局开局的合法目标，防止锁屏逃避点名）。宽限期按阶段区分：**大厅/战报阶段 5 分钟（300 秒）**、**游戏中 3 分钟（180 秒）**，超时后自动降级为 `OFFLINE`。
   - **20 秒回合防卡死自动跳过**：在回合制或传炸弹玩法中（如《高低牌滚雪球》《贪心倒酒杯》《夺命定时炸弹》），若当前操作者切后台进入 `AWAY`（或轮到已处于 `AWAY` 的玩家），服务端立即触发 `MiniGame.onPlayerPresenceChanged` 并启动 **20 秒**恢复倒计时（倒酒中则先安全停止按压防误溢）；20 秒内未切回前台则自动跳过本回合或安全传出炸弹，保障整桌节奏优先，且单回合仅武装一次防止反复切屏无限续命。
   - **`OFFLINE`（异常断线）**：未主动声明 `AWAY` 的网络断开，维持 **60 秒**断线宽限期；宽限期内重连无缝恢复，超时则触发 `MiniGame.onPlayerLeft`（或由房主手动踢出）。
   - **指数退避重连**：前台发生异常断线时，客户端采用带 `±15%` 随机抖动的指数退避（`1s → 2s → 4s → 8s → 最大 15s`）重连，避免 Wi-Fi 瞬断时全桌同时发起重连风暴；`AWAY` 休眠期间不进行任何重连与轮询。
3. **服务端权威时钟**：
   - 所有倒计时（炸弹引爆、抢按判定、盲测 7.77 秒比拼）均以服务端 `Clock` 为准。
   - 如《盲测 7.77 秒》等毫秒级强实时读秒游戏，前端可通过连续 3 次 `PING/PONG` 校准 `offset`，或直接由前端上报本地相对耗时（`releaseAt - pressAt`）并由服务端校验时间窗边界（防止作弊传负数或超长伪造）。

---

## 6. 并发安全、状态机与容错规范

### 6.1 Room Actor 串行投递铁律

- 每个房间在创建时分配一个单线程执行器或有界并发队列（如借助虚拟线程绑定单消费者队列 / `Executors.newSingleThreadExecutor`），并配合全局 `ScheduledExecutorService` 仅用于向房间队列投递 `Tick` 信号。
- **核心约束**：
  - 严禁在 Tomcat / WebSocket I/O 线程中直接读写 `Room` 内集合或调用 `MiniGame` 方法。
  - 定时任务触发后，只能向 `RoomActor` 投递一条 `TickCommand`，由房间线程自己判断是否仍处于对应阶段，彻底消除竞态条件。

### 6.2 幂等防抖与版本校验

- **酒桌狂点防抖**：微醺状态下玩家经常连点两下屏幕。
  - 客户端每次操作生成唯一 `reqId`，服务端每个玩家保留最近 N 条（如 32 条）已处理 `reqId` 缓存，重复 `reqId` 直接忽略或幂等返回。
  - **阶段版本锁（`phaseVersion`）**：任何 `GAME_ACTION` 与 `USE_ITEM` 必须校验 `msg.phaseVersion == room.currentPhaseVersion`；若不一致，直接返回 `ERROR(2003, "局面已变化，操作已失效")`，防止上一秒的延迟点击把下一局直接按爆。

### 6.3 异常隔离与“不炸房”底线

- `RoomActor` 调度 `MiniGame`、`ModifierHook`、`ItemCard` 时，必须包裹 `try-catch (Exception ex)`：
  - 某插件抛出未预期运行时异常时，记录完整堆栈（含房间上下文快照），向全房广播 `ERROR(9001, "本局荷官开小差了")`；
  - 房间自动回退至 `LOBBY` 或允许**房主点击【跳过本局】**继续下一场串烧，**绝对禁止单局插件异常导致整个房间崩溃或服务端进程退出**。

### 6.4 房间生命周期与资源回收

- 房间状态机：`LOBBY（组局大厅）` ⇄ `IN_GAME（游戏中）` → `PENALTY_WINDOW（惩罚结算窗口）` → `SUMMARY（散场战报）` → `CLOSED`。
- **自动回收机制**：
  - 所有玩家断线超过 **30 分钟**，或房间连续 **2 小时**无任何有效操作，定时扫描任务自动触发归档战报（若已有对局数据）并销毁内存中的 `RoomActor`、清理定时任务引用，防止长时间运行内存泄漏。

---

## 7. 编码风格、日志、错误码与 Git 规范

### 7.1 Java 21 编码风格

- **不可变优先**：所有通信 DTO、事件、游戏内部状态优先使用 `record`，状态变更返回新实例，避免共享可变对象引用泄露到外部。
- **穷举分发**：使用 `sealed interface` 配合 `switch` 模式匹配处理指令与事件分发，利用编译器检查遗漏分支。
- **时间可测性**：**禁止在业务逻辑中直接调用 `Instant.now()` 或 `System.currentTimeMillis()`**；引擎核心通过注入 `java.time.Clock` 获取时间，插件通过方法入参 `Instant now` 获取时间。
- **空安全规范**：接口返回值和内部集合禁止返回 `null`（使用 `Optional` 或 `List.of()` / `Map.of()`）；对外 DTO 可选字段需显式标注说明。

### 7.2 结构化日志与 MDC 规范

- 进入 `RoomActor` 处理任意指令或事件前，必须向 SLF4J `MDC` 注入上下文，并在 `finally` 中清理：
  - `roomCode`（4～6 位房间号）
  - `playerId`（当前操作者，系统 Tick 记为 `SYSTEM`）
  - `gameId`（当前进行中的游戏 ID，大厅阶段记为 `NONE`）
- **日志级别约定**：
  - `INFO`：建房、玩家进退房、游戏开始/结束、天灾降临、最终惩罚结果。
  - `DEBUG`：单个玩家高频按键、心跳 `PING/PONG`、状态裁剪耗时。
  - `WARN`：非法 `phaseVersion` 操作、断线超时、重复 `reqId`。
  - `ERROR`：插件异常捕获、序列化失败、持久化写入异常。

### 7.3 统一错误码分层

| 号段 | 归属模块 | 示例错误码 |
| :--- | :--- | :--- |
| `1xxx` | 房间与连接 | `1001` 房间不存在、`1002` 房间已满、`1003` 重连 Token 无效或已过期、`1004` 仅房主可操作 |
| `2xxx` | 游戏与状态机 | `2001` 当前阶段不支持该操作、`2002` 人数不满足该游戏要求、`2003` 局面版本已过期（`phaseVersion` 不匹配）、`2004` 玩家已出局或已提交 |
| `3xxx` | 道具、天灾与暗线 | `3001` 道具不存在或已消耗、`3002` 非当前道具可用时机、`3003` 目标玩家不可选、`3004` 暗线举报冷却中 |
| `9xxx` | 系统与兜底 | `9001` 游戏插件内部异常（已触发安全跳过）、`9002` 协议格式非法、`9999` 未知系统错误 |

### 7.4 Git 与文档同步规范

- 提交信息遵循 **Conventional Commits**：
  - `feat(game): add blind_777 mini game`
  - `feat(item): implement reflect_shield card`
  - `fix(room): prevent duplicate penalty on rapid double tap`
  - `docs(spec): update websocket penalty window protocol`
- **文档同步铁律**：新增/修改 WebSocket 事件字段、`spi` 接口签名或错误码时，**必须在同一个 PR / Commit 中同步更新 `docs/DEV_SPEC.md`**。

---

## 8. 测试与酒桌实测验收规范

### 8.1 单元测试必测清单（每新增一个插件必须全部覆盖）

所有插件单测禁止启动完整 Spring 容器，直接构造纯 Java 单元测试并注入可控 `Clock`（或手工推进 `Instant`），必须覆盖以下 5 类用例：

1. **正常完局路径**：从 `onStart` 到全员完成操作并正确结算 `DrinkPenaltyEvent`。
2. **人数边界测试**：`minPlayers` 最小局与 `maxPlayers` 满员局的视图与结算表现。
3. **中途掉线/离场容错**：关键回合玩家触发 `onPlayerLeft` 后，游戏是否能够正常推进而不会永久死锁。
4. **非法与重复操作防御**：非当前回合玩家操作、已淘汰玩家操作、重复提交同一动作，均应被安全拒绝或忽略且状态不被破坏。
5. **视角隔离断言**：遍历调用 `buildPlayerView` 和 `buildScreenView`，断言玩家 A 看不到玩家 B 的底牌/暗线，公屏不包含未揭晓的秘密字段。

### 8.2 集成测试必测清单

- **惩罚管道正交测试**：验证“小游戏产出惩罚 + 天灾翻倍/连坐 + 玩家打出反射盾/拉垫背 + 战报累计”整条链路的最终人头与杯数精确一致。
- **断线重连并发压测**：模拟 12 名并发玩家在同一秒发送动作与重连请求，验证 `RoomActor` 无异常、无 `seq` 乱序、无重复惩罚事件。

### 8.3 真实酒桌场景实测 Checklist（上线前必过）

每次准备拿给朋友实战前，必须用真机在桌面/酒吧弱网下跑通以下验证：

- [ ] **微信内置浏览器兼容**：通过微信扫一扫直接打开 H5，完成进房、摇一摇/点击、收发 WebSocket 全流程，无缓存死页面问题。
- [ ] **锁屏切后台 15 秒恢复**：手机锁屏或切回微信聊完天切回页面，1 秒内自动完成 `RECONNECT` 并恢复正确画面，无按钮失灵。
- [ ] **多人同毫秒抢按**：4 台以上手机同时狂点抢按按钮或连续双击，后台仅产生一次合法判定，不出现双倍罚酒弹窗。
- [ ] **iOS Safari 声音与震动降级**：明确 iOS Safari 不支持 `navigator.vibrate()` 且自动播放音频需首次手势解锁；入房点“确认入座”时即完成音频上下文解锁，震动不可用时必须有**全屏强闪烁视觉补偿**（红屏爆闪）。
- [ ] **桌面公屏横屏适配**：找一台平板或备用手机选择 `DISPLAY` 角色横放在桌心，字体在 1.5 米外清晰可读，不展示任何个人底牌。
