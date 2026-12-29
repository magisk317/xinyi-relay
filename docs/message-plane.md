# 消息平面（Message Plane）

最后更新：2026-12-29 · 分支：`feat/message-plane`

## 总览

消息平面是继设备管理平面（device/config/action）与转发记录平面（records）之后的第三个平面：**任意主题消息的发布-送达**。它统一收拢三条来源，收敛为一套后端寻址模型与一套手机侧呈现：

- **A 腿**：后端消息 + 手机 WS 订阅（长连接推送到 adj=0 钉死的 agent 进程）。
- **B 腿**：手机上的 UnifiedPush receiver（UP distributor 以广播发给静态 `BroadcastReceiver`，进程被系统拉起即可收）。
- **C 腿**：内建 UP distributor（复用 A 腿的 WS 传输 + 注册表，向第三方 UP 应用广播）。

三条腿共用同一张后端表与同一组 WS envelope，topic 寻址从第一天就是存储与传输的原生维度，C 只是 A 的注册表 + 本地广播 + 管理 UI，不引入新传输。

## 为什么现在可行

- 保活不是负债：agent 进程由 `system_server` hook 钉死（`magisk-xposed-kit` keepalive，adj=0），A 腿 WS 挂在常驻进程上，无新增前台服务。
- B 腿天然无常驻要求：UP 语义就是"distributor 拉 receiver"。
- 鉴权缺口唯一：机器对机器发消息需要 **user 级 API token**（现 auth 面只有 session / desktop_session / device 三种）。

## 架构

### 存储与寻址（backend）

```
msg_topics   (id, user_id, name, created_at)          -- name 在 user 内唯一
msg_messages (id, topic_id, seq, payload jsonb, created_at, expires_at)
msg_subs     (id, topic_id, device_id, cursor_seq, acked_seq, updated_at)
user_api_tokens (id, user_id, name, token_hash, created_at, last_used_at, revoked_at)
```

- `seq` 为 topic 内单调递增（发号 = `MAX(seq)+1` 行锁，同 topic 串行发布可接受）。
- 拉取兜底（pull）= `WHERE seq > cursor ORDER BY seq LIMIT n`；ack 推进 `acked_seq`。
- 保留策略：仿 records 的 prune（`expires_at` 过期即删，默认 30 天，可配）。

### API 面（全部走新 authKind=api_token）

| 路由 | 方法 | 语义 |
|---|---|---|
| `/api/v1/messages/publish` | POST | `{topic, payload, ttlSeconds?}` → `{topicId, seq}` |
| `/api/v1/messages/topics` | GET/POST | 列出 / 创建 topic |
| `/api/v1/messages/{topicId}/pull` | GET | `?cursor=&limit=` → `{messages, nextCursor}` |
| `/api/v1/messages/{topicId}/ack` | POST | `{seq}` 推进设备游标 |
| `/api/v1/messages/tokens` | GET/POST/DELETE | API token 管理（仅 console session 可用，token 明文只在创建时回显一次） |

- publish 加限流（仿 `loginLimiter` 的独立令牌桶）。
- WS：`/api/v1/realtime/ws` 增加 **subscribe/unsubscribe 帧**；`message.delivered` 事件按 topic fan-out（hub 仍是 per-user `Broadcast`，topic 过滤在手机端与 store 游标层完成，hub 不加新概念）。
- device WS 鉴权腿：现端点仅 `withConsoleAuth`，新增设备 token 鉴权共用同一升级路径。

### Realtime 契约

`RealtimeApiContracts.kt` 的 allowedTypes 增加 `message.delivered`；envelope 负载带 `{topicId, topic, seq, payload}`。

### 手机侧（Kotlin）

- `MessageIngress`（modules/relay 内新 commonMain 组件）：A 腿 WS 帧与 B 腿 UP intent 都归一为 `IncomingMessage(topic, payload, source)`，交给通知 + 记录两条呈现。
- UP receiver：监听 `org.unifiedpush.android.connector` 三动作（MESSAGE / REGISTRATION_ID / UNREGISTERED；distributor→app 方向用 connector 命名空间，app→distributor 方向才是 `org.unifiedpush.android.distributor.REGISTER` / `.UNREGISTER`）的 `BroadcastReceiver` + registration Activity，B 腿独立可用，不依赖 C。
- C 腿 distributor：注册表（Room）+ 向注册过的 receiver 显式广播 + 设置页管理 UI；消息源就是 A 腿 WS 订阅。

### 可拔插

全部手机侧新代码按 **E2EE 插件模子**做成可拔插模块：

- 宿主（GitHub flavor）不静态链接消息平面模块；模块独立 APK，经 `PluginEntry.install(context)` 反射装载（`DexClassLoader`，与 `features/matrix-e2ee-plugin` 同机制）。
- `plugin-manifest.json` 沿用 `sdkVersion` / `contractVersion` / `minBaseVersionCode` 协商。
- 宿主接线点仿 `SenderRuntimeBridge`：一处配置 + 一处 provider 注册。
- 后端 API 不门控（表与端点对未装插件的宿主只是闲置）。

## 切片

- **S0（鉴权切片）**：`user_api_tokens` 表 + `attemptAPIToken`/`withAPIToken` 中间件 + token 管理端点。先行，publish/pull 都踩在它上面。
- **S1（后端平面）**：migration `0007_message_plane.sql`、`store/messages.go`、dataStore 聚合扩展、publish/topics/pull/ack handler、`message.delivered` hub 事件、契约面（Kotlin route/DTO + codegen 重生成 + 漂移测试更新）。
- **S2（B 腿）**：UP receiver 模块 + MessageIngress + 通知/记录呈现。独立可验收（用 curl + API token publish 手工验）。
- **S3（A 腿）**：手机 WS 订阅循环（挂 RemoteAgentRepository 的 agent 循环）+ subscribe 帧 + device WS 鉴权腿。
- **S4（C 腿）**：distributor 注册表 + 广播 + 管理 UI。

## 验收

- 后端：`go test ./...` 绿；openapi 契约 drift 测试绿（Kotlin 源 → 生成物 → `frontend/shared/contracts/openapi.json` 三方一致）；migration 版本号连续（0007）。
- S2：curl publish → 第三方 UP 测试应用收到消息（端到端）。
- S3：断线重连后按游标补齐（pull 兜底与 WS 推送不重不漏，以 seq 幂等）。
- S4：UP-Sender-Test 对本机 distributor 注册/收发全绿。

## 边界与已知取舍

- hub 无 topic 级 fan-out：单用户消息量小，per-user 广播 + 端侧过滤够用；量级变化再改 hub。
- topic 不支持跨用户投递（user_id 硬隔离）。
- API token 为 user 级、不可限 topic 作用域（v1 取舍，revoked_at 即全量吊销）。
