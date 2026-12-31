# 系统架构与代码分层

最后更新：2026-10-02

## 总览

四端架构：`Android Agent + Backend + Web Frontend + KMP Desktop`

- Android 端负责短信/通知/来电采集、验证码自动输入、Xposed hook 能力。
- 控制台能力由远程 Backend 提供，Web / Desktop 共用同一套 API。
- 部署策略：本地优先（Docker Compose），可扩展到公网。
- API 合同中心：`frontend/shared/contracts/openapi.json`；它现在由 backend `internal/http` 的 assembler 生成，但 auth/system/device-config/read-model schema 与 route metadata 已大部分先从 `relay/contract` 生成到 backend，再由 assembler 合并，`frontend/shared/contracts/console.generated.ts` 再由它生成，四端均有 drift test。

### 桌面端布局

桌面端是 Kotlin Multiplatform + Compose Multiplatform 的**单轨**应用（原先的 Rust/Tauri 轨已于 2026-10-04 退役删除，恢复点见 tag `tauri-retirement`）：

- `:desktop`（Compose Desktop 应用壳）+ `:desktop:core`（store/sync 领域逻辑）+ `:desktop:data`（Room KMP 本地库与旧库导入）。
- 它不并入 Android 的 M3/miuix 双轨门禁，`magisk-ci-toolkit/checks/dual_track_check.py` 通过 `scripts/config/dual-track.json` 按 `desktop/`、`modules/desktop/` 路径前缀豁免；也不经 `:magisk-ui-kit`（见 `docs/DESKTOP.md`「UI 组件语言的取舍」）。
- 与 Web 端共用同一套 Console API（`docs/DESKTOP.md` 记录移植来源与 parity 状态）。

## Gradle 坐标与物理路径

下文模块名优先使用 **Gradle 逻辑坐标**（`:` 风格，叙述里常写成 `hook/entry`）。源码目录与坐标并不总是 1:1，对照如下：

| 叙述 / Gradle 坐标 | 物理目录 |
|---|---|
| `:app` / `app` | `app/` |
| `:hook:entry` / `hook/entry` | `modules/hook/entry/` |
| `:runtime` / `runtime` | `modules/runtime/` |
| `:mobile:core` / `mobile:core` | `mobile/core/` |
| `:policy` / `policy` | `modules/policy/` |
| `:relay:android` / `relay/android` | `modules/relay/android/` |
| `:relay:contract` / `relay/contract` | `modules/relay/contract/` |
| `io.github.magisk317.kit:forward-engine*`（制品） | shared/magisk-forward-core Maven registry（Wave 3 制品化，原 `relay/engine`） |
| `io.github.magisk317.kit:forward-engine-api*`（制品） | shared/magisk-forward-core Maven registry（Wave 3 制品化，原 `relay/engine/api`） |
| `io.github.magisk317.kit:forward-net*`（制品） | shared/magisk-forward-core Maven registry（Wave 3 制品化，原 `relay/net`） |
| `io.github.magisk317.kit:forward-sender-{github,play}`（制品） | shared/magisk-forward-core Maven registry（Wave 3 制品化，原 `relay/sender`；flavor 轴改显式配对） |
| `io.github.magisk317.kit:forward-sender-api*`（制品） | shared/magisk-forward-core Maven registry（Wave 3 制品化，原 `relay/sender/api`） |
| `:relay:matrix-e2ee` / `relay/matrix-e2ee` | `modules/relay/matrix-e2ee/` |
| `:xpbridge:core` / `xpbridge/core` | `modules/xpbridge/core/` |
| `:xpbridge:android:api` / `xpbridge/android/api` | `modules/xpbridge/android/api/` |
| `:desktop` / `desktop` | `desktop/` |
| `:desktop:core` / `desktop/core` | `modules/desktop/core/` |
| `:desktop:data` / `desktop/data` | `modules/desktop/data/` |
| `io.github.magisk317.kit:uikit*`（制品） | shared/magisk-ui-kit Maven registry（Wave 2 制品化） |
| `:mobile:ui` / `mobile/ui` | `mobile/ui/` |
| `:mobile:feature:*` / `mobile/feature/*` | `mobile/feature/*/` |
| `:features:matrix_e2ee` | `features/matrix-e2ee/` |
| `:features:matrix_e2ee_plugin` | `features/matrix-e2ee-plugin/` |
| `io.github.magisk317.kit:smscode-*`（制品） | shared/magisk-smscode-core Maven registry（Wave 3 制品化，原 `smscode/core/*` 子模块） |
| `io.github.magisk317.kit:forward-{contract,capture,runtime,db,security}`（制品） | shared/magisk-forward-core Maven registry（Wave 3 制品化，原 `forward/core/*` 子模块） |

查找真实路径时以 `settings.gradle.kts` 的 `project(...).projectDir` 为准，不要假设“Gradle 名 = 仓库根下同名目录”。

### Kotlin Multiplatform 源集约定

`:relay:contract`、`:relay:sender:api`、`:policy`、`:relay:net`、`:relay:engine:api`、`:relay:engine`、`:relay:matrix-e2ee`、`:desktop:core`、`:desktop:data` 已迁到 Kotlin Multiplatform，其源码布局与 Android 单平台模块不同：

| 源集 | 编译目标 | 放什么 |
|---|---|---|
| `src/commonMain/kotlin` | 所有目标 | 平台中立逻辑：contract DTO、JSON codec、Resolver 策略、sender 设置清洗与草稿 |
| `src/androidMain/kotlin` | Android | 依赖 Android 框架或 `@Parcelize Parcelable` 模型（如 `Sender`/`Rule`）的入口；以 commonMain 实现的扩展函数形式存在 |
| `src/jvmMain/kotlin` | JVM | Room KMP 的 driver/transaction 绑定、OkHttp 实现、`expect/actual` 的 actual |
| `src/jvmTest/kotlin` | JVM 测试 | KMP 模块的单元测试；`jvmTest` 是这些模块唯一实际注册的测试编译 |

新增这类模块代码时的三条硬规则：

- 遗产目录（`src/main/`、`src/test/`）在 KMP 模块里**不参与编译**，文件必须放进带源集名的子目录，否则静默失效（曾造成 `WorkModeResolverPropertyTest` 变成永不执行的死测试）。
- 跨包调用 commonMain 里的**顶层扩展函数**必须在调用点显式 `import`（object 成员则不需要）；`Type::extFun` 的方法引用同样需要导入。
- 平台专属入口不要塞进 commonMain 再把调用方改成反射/判空，留在对应 sourceSet 做薄封装，commonMain 只保留可共享的纯逻辑。
- `jvm()` + `android()` 双目标模块（如 `relay/net`）两边都是 JVM 字节码，纯 JDK API（`java.net.Proxy` 等）与 JVM 库（OkHttp、协程）可直接进 commonMain，不必拆 `expect/actual`；手写 dependsOn 接线反而会触发默认层级模板 fallback 警告。

`:desktop` 与 `:desktop:core`/`:desktop:data` 只有 `jvm()` 目标，因此它们的 `commonMain` 与 `jvmMain` 在编译产物上等价，但仍按上述布局分层，方便后续追加 `androidMain` 复用同一份 store/sync 逻辑。


## 代码库分层

### `app`

Android 应用壳。打包 `hook/entry`、`:mobile:core`、`policy`、`mobile/ui`、feature 模块、`relay/android`、`xpbridge/core` 等。

- 允许：`:mobile:core`、`policy`、`hook/entry`、`relay/android`、`mobile/ui`、`mobile/feature/*`、`xpbridge/core`、`smscode-core/verification`、`smscode-core/hook`
- 禁止：直接依赖 `runtime`（`verifyNoRuntimePipelineLeak` 源码级禁令）

### `hook/entry`

Xposed/libxposed 入口和 hook 调度。hook 侧负责采集/解析/拦截，不直接做 sender 选择、路由、结果落库。

- 允许：`runtime`、`relay/android`、`xpbridge/core`、`relay/contract`、`smscode-core/*`
- 禁止：`:mobile:core`

### `xpbridge/core`

Xposed hook 侧 facade 与协调器。通过 `:xpbridge:android:api` 消费 runtime bridge，不拥有 runtime 实现。

- 允许：`xpbridge/android/api`、`relay/contract`、共享 hook/runtime contract
- 禁止：`runtime`、`relay/android`、`relay/engine` 实现、`smscode-core/domain`、Compose

### `xpbridge/android/api`

Xposed/runtime 之间的 Android API 边界，当前拥有 `XpSmsDispatchRuntimeBridge` 与 Noop。方法签名复用 `relay/contract` 中的平台中立 DTO；实现位于 `runtime`。

- 允许：Android SDK、`relay/contract`
- 禁止：`runtime`、`xpbridge/core`、`relay/android` 及 data/domain/platform 实现包

### `smscode-core:hook` 宿主契约

`HookHostCapabilities`（`io.github.magisk317.smscode.xposed.hook`，smscode-core 3c956f9）是共享
短信 hook 层消费的唯一宿主能力契约；域 hooks（转发主链、保活、验证偏好）不进入契约。本仓为参考
实现：`modules/hook/entry` 的 `XinyiHookHostCapabilities`
（`io.github.magisk317.relay.xp.hook.helper`）经 `xpbridge` 接线实现契约，
`SmsHookRuntimeSession` 负责生命周期（`@Volatile` + `synchronized` resolve/heartbeat 注入）；
XposedSmsCode 以 `XscHookHostCapabilities` + 同名 session 对等落地。派发标记
`SmsIntentHookSupport.markDispatchHandled(intent, action, handlerKey)` 为三参，两仓保持同一
arity。契约变更必须同批同步两仓适配器并 bump 全部父仓 gitlink。

### `relay/contract`

项目级稳定 contract：常量、设置模型、repository 接口、远程同步接口、JSON codec、设备 mirror DTO、sender active schedule 真源。`RelayJson` 是业务 JSON 首选入口。Android 图标编码等平台实现归 `relay/android`；Xposed Android runtime bridge API 归 `xpbridge/android/api`。

### `relay/engine/api`

运行时/UI 共享的 engine API：事件模型、sender 模型、`SenderDispatcher`、`SenderSelector`、service 接口。上层模块优先依赖此模块，不直接依赖 `:relay:engine`。

### `relay/engine`

纯领域实现：`ForwardFilterEngine`、`NotifyRoutingResolver`。KMP 模块（`jvm()` + `android()`），二者都在 `src/commonMain`；对通道集合只要求 `SenderIdentity { id }`，平台模型 `Sender` 在 `:relay:engine:api` 的 androidMain 里实现该接口。对外通过 `:relay:engine:api` 暴露。`ForwardFilterEngineTest`/`NotifyRoutingResolverTest` 在 `src/jvmTest`，由 CI 的 `:relay:engine:jvmTest` 执行。

### `relay/net`

共享 HTTP client。`RelayHttpClients.default` 配置 `callTimeout(30s)` 上限。

### `relay/security`

共享密码学原语模块，当前持有 `AesGcmEnvelopeCipher`（AES-GCM 信封加密）与对应测试。模块自身
不依赖 relay 其他模块，由 `relay/sender` 与 `:mobile:core` 两个消费方使用。

- 允许：密码学/编码标准库能力（不引入 relay 内部依赖）
- 禁止：Compose、网络、sender/engine 业务策略

### `relay/sender`

sender 配置模型、发送实现、发送结果模型。通过 `SenderRuntimeInstaller` 装配到 `relay/engine/api` service registry。

- 允许：`relay/sender/api`、`relay/engine/api`、`relay/net`、`relay/contract`、`smscode-core/contract`
- 禁止：`relay/engine` 实现

### `relay/matrix-e2ee`

产品内 Matrix E2EE 唯一实现，持有 Matrix SDK sender、verification、room crypto state 和
对应测试。它通过 `relay/sender/api` 的 `MatrixE2eeHost` 端口使用 sender 侧的认证、明文回退、
格式化与日志策略，避免依赖 `relay/sender` 实现或任一打包入口。

KMP 模块（`jvm()` + `android()`）：`MatrixE2eeSendPolicy`（E2EE 通道选择、发送流水线顺序、
登录会话复用、失败原因归类、store 路径哈希）、`RoomCryptoState`（房间加密状态查询与缓存）、
`MatrixE2eeHostAccess`（`MatrixUtils`/`SLog` 端口封装）都在 `src/commonMain`，不碰 Android
`Context` 与 Matrix SDK；`MatrixE2eeRuntime`、`MatrixE2eeVerificationRuntime`、`MatrixE2eePlatform`
留在 `src/androidMain`，由它们持有 SDK 客户端与会话。`src/test` 里的 8 个测试已迁到
`src/jvmTest`，由 CI 的 `:relay:matrix-e2ee:jvmTest` 执行。

- 允许：`relay/sender/api`、`relay/net`、Matrix SDK
- 禁止：`app`、`features/matrix-e2ee`、`features/matrix-e2ee-plugin`、`relay/sender` 实现
- 主 APK 任何 flavor 都不静态依赖本模块：Play 由动态 feature 携带，GitHub 由独立插件
  APK（`features/matrix-e2ee-plugin`）在运行时经 DexClassLoader 加载

### `relay/android`

Android 平台数据源与 adapter：Room、DataStore、PrefsReader、DBProvider、诊断、日志落地，以及应用图标解析/编码等 PackageManager/graphics 能力。

- 允许：`relay/engine/api`、`relay/sender`（implementation，不传递暴露）、`relay/contract`、`smscode-core/domain`、`smscode-core/runtime`
- 禁止：`relay/engine` 实现

### `runtime`

运行时装配、主 pipeline、repository 实现、远程 agent、调度、IPC adapter。

- 通过 `RuntimeDependencies` 接口解析依赖，不直接依赖 Koin
- 通过 `verifyNoComposeUiLeak` 禁止 Compose UI
- 不依赖 `relay/sender` 实现，sender 能力通过 `relay/engine/api` service 接口访问

子包：`bootstrap`（`RuntimeDependencies`）、`domain`（pipeline/filter/routing/recovery/schedule）、`data`（remote API/repository/backup）、`platform`（IPC/BroadcastReceiver/reminder）。

### `:mobile:core`

应用侧 facade、initializer、Koin binding、系统能力协调层。`RuntimeGraph` 是 Koin 的类型化 facade，仅供 `:mobile:core` 内部使用。

- 允许：`runtime`（implementation，不传递暴露）、`policy`、`relay/engine/api`、`relay/android`、`relay/contract`、`magisk-ui-kit`、`smscode-core/*`
- 禁止：`xpbridge/core`、`webui` 包（`verifyNoWebUiLeak`）

### `policy`

Xposed 运行时状态与 feature gating 策略层：`XposedRuntimeState`、`FeatureGate`、权限与电池优化相关策略。从 `:mobile:core` 拆出，供 app、`:mobile:core` 与部分 feature 使用。

- Xposed 运行时是否在线不是产品 flavor，而是同一个 APK 的运行时能力状态：检测到有效
  libxposed runtime/本次开机 hook 心跳时为 active，否则为 inactive。
- 权限按当前发行 manifest 求交并下沉到具体能力：root 桥（PermissionBridge）只对 manifest
  已声明的权限生成授予命令；Play 即使移除了电话权限，仍可以通知监听等合规能力运行。
- libxposed service bind/died 后必须立即重算模式并协调 `CallStateMonitor`；安装/更新后的
  电话进程重启只允许在成功 bind 后触发。
- MMS 的 Notification.ind metadata parser 随 APK 交付，禁止反射未打包的
  `com.google.android.mms` 隐藏实现。解析异常需记录结构化原因并安全降级。
- 彩信接线走 Xposed 通道：`com.android.mms` 入口 hook 与短信同点位观察
  `WAP_PUSH_RECEIVED`，只转发通知 metadata（发件人/主题/位置/事务号，主题按
  charset 声明解码），PDU 类型非 notification 时直接跳过，绝不下载正文与附件；
  事件按内容哈希出稳定 eventId，随普通短信消息类型开关，msgType 保持 sms。
- 通话结束的 CallLog 补全是有上限、可取消的延迟解析；已有直接/recent ingress 号码或无
  `READ_CALL_LOG` 时不得查询，模式切换/新通话需取消旧等待，最终事件只派发一次。

- Gradle：`:policy`；物理目录：`modules/policy/`
- 允许：Android/Kotlin 标准库与策略所需的轻量依赖（见 `modules/policy/build.gradle.kts`）
- 禁止：Compose UI、`relay/engine` 实现、直接依赖 hook 进程专用 API

### `mobile/feature/*`

业务功能组件化。`mobile:feature:common` 是共享 UI 工具层；**不**通过 `api()` 重导出 relay 依赖（`implementation` 即可）。各 feature 须显式声明自己真正用到的 `:relay:*` / `:core` / `:policy` / `:smscode-core:*`。

- Feature 模块可依赖：`mobile:feature:common`、`:core`、`:policy`、`:relay:engine:api`、`:relay:contract`、`:relay:android`、`:relay:sender:api`、`:magisk-ui-kit`、`:smscode-core:*`（按需）
- 业务 Feature 之间原则上不得相互依赖

### `mobile/ui`

UI 组装壳与协调层。原 2.4 万行 god module 已拆分为 `mobile:feature:*` 子模块，入度仅 1（只被 `app` 依赖）。

- 禁止：`runtime`、`xpbridge/core`、`relay/engine` 实现、`relay/sender` 实现（用 `relay/sender/api`）
- 顶层主界面使用 `magisk-ui-kit:MainTabScaffold` + typed `NavHost`：5 个主 tab 是独立
  destination，详情/配置页继续走 stack 路由；不再使用 `HorizontalPager` 作为主导航宿主。
- tab 转场、compact chrome inset 与双击刷新判定由 ui-kit 提供，父模块仍拥有 typed route、
  业务页、刷新信号和滚动 chrome 策略。

### `features/*`

Play Feature Delivery 动态下发模块（如 `features/matrix-e2ee`），隔离重型依赖。
Matrix dynamic feature 只负责 SDK 初始化及 provider 注册，业务实现来自
`:relay:matrix-e2ee`，不得在 feature 内复制 sender、verification 或 room state。

### `desktop`

Compose Desktop 应用壳（KMP 化新轨的入口层）。承载窗口装配、Compose UI、会话与本
地 HTTP/远程客户端，并持有唯一的本地运行时组合根 `DesktopLocalRuntime`。

- 允许：`desktop/core`、`relay/contract`、`relay/sender/api`、`relay/net`
- 禁止：`desktop/data`（经 `:desktop:core` 传递开放）、`:magisk-ui-kit`、Android 双轨组件语言

### `desktop/core`

桌面端 store/sync 领域层，`sqlite_store.rs` 与 `sync.rs` 的一对一 Kotlin 移植。

- 构成：`Store` 接口与 `DesktopLocalStore` 实现、`SyncEngine`（pull/push/initialPull，
  单飞与 5 分钟节流语义照搬 Rust）、`RemoteStore` 接口与 OkHttp 实现、`Clock`/摘要/随机
  等平台绑定（`commonMain` 声明 `expect`，jvmMain 提供 actual）
- 通过 `RemoteStore.asRemoteView()` 把 HTTP 面收窄成 `SyncEngine.RemoteView`，引擎自身的
  测试不必实现十个 console-only 端点
- 允许：`desktop/data`（`api`，让上层直接拿到 Room 生成的 DAO 与实体）、OkHttp、协程、序列化
- 禁止：Compose、App 壳层、Android 框架

### `desktop/data`

Room KMP 本地库与旧库导入。schema 逐列对齐 Rust/Tauri 现役端，使现有
`local-data.db` 能行对行导入。

- 构成：`DesktopDatabase`（含 Room 无法注解表达的两个部分索引）、四个 DAO 与实体、
  `DesktopDatabaseFactory`（`open`/`inMemory`/`defaultDirectory`）、
  `LegacyDatabaseImporter`（`LegacyDatabaseImporterTest` 覆盖旧库搬迁）
- JVM 侧使用 `BundledSQLiteDriver`，事务经 `useWriterConnection` + `deferredTransaction`
  完成（room-ktx 的 `withTransaction` 是 Android-only）
- 允许：Room、androidx.sqlite、KSP room 编译器
- 禁止：网络、Compose、业务策略（规则与同步语义归 `desktop/core`）

## relay 拓扑与共享子模块注记（2026-10-15）

- relay 九模块（`contract`/`engine:api`/`engine`/`sender:api`/`sender`/`net`/`security`/`matrix-e2ee`/`android`）经消费方盘点粒度合理，全部保留；api/impl 成对为刻意分层，不是重复实现。
- `settings.gradle.kts` 中 `:hook`/`:relay`/`:xpbridge`/`:xpbridge:android` 的 projectDir 伞形映射是 `:hook:entry`、`:relay:*`、`:xpbridge:*` 等嵌套子项目的父目录必要声明，删除会导致配置失败（`Configuring project ':xpbridge:android' without an existing directory is not allowed`）。
- `features/*` 为运行时插件入口（Play 动态下发 / 独立插件 APK），不属于 relay 依赖图本体。
- 跨仓共享子模块 pin 矩阵以 AGENTS.md「Cross-Repo Submodule Pin Matrix」为唯一真源。本处不再复刻具体 SHA，避免第二真源腐化；实查当前检出用 `git submodule status`。

## 边界守护

```bash
./gradlew check  # 聚合 verifyModuleBoundaries + verifyStructureBoundaries + verifyEmbeddedSubmodules + verifyDependencyGovernance
bash "$MAGISK_CI_TOOLKIT_DIR/gradle/verify_consumer_compat.sh" --root "$PWD" --config scripts/config/compat-check.json --toolkit "$MAGISK_CI_TOOLKIT_DIR"  # 共享子模块兼容面
```

完整边界规则表见上文各模块的"允许/禁止"列表。守护脚本：`scripts/checks/verify_module_boundaries.sh`。

`verifyModuleBoundaries` 会先重放全部合同生成器（`scripts/codegen/*.py --check`）再做模块
规则校验；生成器通过 `scripts/codegen/kmp_source.py` 的 `resolve_source()` 按源集定位
KMP 模块里的 contract 源文件，因此 contract 源在 `commonMain`/`androidMain` 之间搬迁不会
让门禁拿到陈旧路径。

## 运行时主链

装配：`:runtime` 通过 `RuntimeDependencies`（service-locator）解析单例；`:mobile:core` 通过 `RuntimeGraph`（Koin facade）访问同一批实例。

处理顺序：采集原始事件 → `RelayEvent` → `EventGatekeeper`（gate）→ 记录写入 → 特殊提醒 → `SenderSelector`（选择/路由）→ `SenderDispatcher`（下发）→ `DispatchResultWriter`（结果写回）。

同步触发：`EventPipeline.finally` 是唯一 sync owner，通过 `messageSyncTrigger` 回调调用 `scheduleMessageTriggeredSync`。

## 配置访问

### 矩阵

| 配置域 | 唯一写入口 | UI 读取 | runtime 读取 |
|--------|-----------|---------|-------------|
| 模块总开关/显示模式 | `SettingsRepository.updateGeneralSettings()` | repository | `PrefsReader.isEnabled()` |
| 验证码功能 | `SettingsRepository.updateVerificationSettings()` | repository | `PrefsReader.verificationFeaturesEnabled()` |
| 转发功能 | `SettingsRepository.updateRelaySettings()` | repository | `PrefsReader.relayFeaturesEnabled()` |
| 特殊提醒 | `SettingsRepository.updateSpecialAlertSettings()` | repository | `PrefsReader.lowBatteryReminderEnabled()` |
| 记录设置 | `SettingsRepository.updateRecordSettings()` | repository | `PrefsReader.recordCodeSmsEnabled()` |
| 高级诊断 | `SettingsRepository.updateDiagnosticsSettings()` | repository | `PrefsReader.forceStopRecoveryEnabled()` |
| IPC token | `SecurityInitializer` | 不暴露 | `PrefsReader.getIpcToken()` |

### 规则

- UI 优先 repository，不直接拼 pref key、不依赖 Provider URI。
- Web/Desktop 统一通过 Backend API 访问，不直接访问 Android 端数据层。
- 设备 mirror 的 clone / normalize 逻辑统一经由 `frontend/shared/configRoot.ts`，Web/Desktop 共享。
- `frontend/shared/contracts/configRoot.generated.ts` 由
  `scripts/codegen/generate_config_root_contract.py` 从
  `relay/contract/model/LocalConfigMirrorPayload.kt` 生成。
- OpenAPI schema 片段由 `scripts/codegen/generate_openapi_schemas.py` 从
  `relay/contract/remote/*Contracts.kt` 生成，再由 backend OpenAPI builder
  合并进最终 `openapi.json`。
- OpenAPI route metadata 由
  `scripts/codegen/generate_openapi_route_contracts.py` 从
  `relay/contract/remote/OpenApiRouteContracts.kt` 生成，再由 backend
  builder 合并进最终 `openapi.json`。
- sender 字段 schema 由 `scripts/codegen/generate_sender_schema_contract.py` 从 Kotlin 生成。

### Xposed 跨进程读取

`PrefsReader` 是唯一入口，读取链路：`remote_libxposed` → `default`。不扩展为 UI 通用配置 facade。

### 远程配置同步与冲突策略

- Android 本地配置是唯一真源，先本地 commit，再异步 push device mirror。
- Web / Desktop 不直接写 mirror，只向目标设备提交 `ConfigMutationBatch`
  命令。
- Backend mirror 与 pending command 均按设备隔离；pending command 只表示乐观状态，
  设备成功应用并 ack 前不得修改 mirror。
- 同一设备连续排队时，下一条命令以最新 pending `targetRevision` 为基线；首次绑定仅在
  本地 revision 为 `0` 且没有 dirty state 时允许导入远端初始 mirror。
- 命令基线落后时，Backend 返回 `stale_base_revision`；前端必须刷新目标
  设备 mirror 后重建 mutation，而不是套用旧的共享 snapshot merge 逻辑。
- 已被更新 mirror 越过的旧命令会变成 stale，不允许再覆盖设备上的更新本地
  revision。
- 活跃 wire 字段使用 `mirrorContent`，写操作只接受 typed mutation；`config_snapshots`
  与 SQLite `snapshot` 仅是一次性迁移或本地存储实现细节，不得恢复为共享配置真源。

### 多设备数据隔离

| 数据 | 隔离维度 | 说明 |
|------|---------|------|
| 记录（relay_records） | 按设备（`device_id`） | 每条记录由后端从 Bearer token 解析 device_id 写入，`(device_id, event_id)` 唯一索引保证幂等。两台手机同步到同一后端不会混杂。 |
| 设备配置镜像（device_config_mirrors） | 按设备 | Backend 只保存每台设备最新 mirror 与 revision，用于 Web/Desktop 读取和命令基线校验。 |
| 设备配置命令（device_config_commands） | 按设备 | Web/Desktop 写入的是排队命令；设备上线后按 revision 顺序拉取、应用并 ack。 |
| 设备配置审计（device_config_audit_logs） | 按设备 | 记录谁对哪台设备发了什么 mutation、设备何时应用、结果如何。 |
| 设备动作指令（device_actions） | 按设备 | WebUI/App 排队一次性动作（白名单 SET_RINGER_MODE / SET_INTERRUPTION_FILTER，params 单键取值校验），无 revision 语义；设备随配置周期 pull 下发、执行一次并经 `agent/actions:ack` 回执 done/failed，失败带 failureReason，actor_type/actor_id 审计字段齐全。 |
| 设备信息（devices） | 按设备 | 每台设备独立注册，独立 token。 |

## 后续演进

1. ~~共享配置编辑器 hook~~ — shared 目录无 React 依赖，hooks 无法提取到 shared；当前主路径已经切到“设备上下文 + typed mutation + 命令队列”，UI 层保持各端独立。
2. 收敛 Web / Desktop 功能 parity — SenderFieldEditor/SendersPage 仍有 UI 层重复，因设计系统差异保持各端独立。
3. 前端静态资源纳入远端镜像链。
4. 扩展 OpenAPI schema 覆盖新增 endpoint。
5. 桌面端独立运行：
   - ✅ SQLite Store（`sqlite_store.rs`）+ Store trait 抽象
   - ✅ pull/push 同步（`sync.rs`）+ Hybrid 自动定期同步（5 分钟）
   - ✅ 本地 HTTP server（`local_server.rs`，axum），Local/Hybrid 模式自动启动，绑定 `0.0.0.0:0`，端点：
     - `POST /api/v1/devices/register` — 设备注册
     - `POST /api/v1/heartbeat` — 心跳
     - `POST /api/v1/records/batch` — 记录上传
     - `GET /api/v1/devices/{id}/config` / `POST /api/v1/devices/{id}/config/commands` — 设备级配置 mirror 与命令队列
     - `GET /api/v1/devices`、`GET /api/v1/records`、`GET /api/v1/system/info`、`GET /healthz`
   - ✅ 冲突解决 UI — SyncResultCard 显示 local vs remote revision + 操作提示
   - ✅ 数据库导出（`desktop_export_database` 复制 SQLite 到 Downloads）
   - ✅ 数据库导入（`desktop_import_database` 替换并重新打开连接）
   - ✅ 本地模式概览页 — 显示 SQLite 统计（设备数、记录数、配置 revision）
   - ✅ push 同步 — 仅推送 config（records/devices 由 Android 设备直接上传后端，Desktop 是消费者无需反向推送，`RemoteStore::upsert_*` 故意 no-op）

## 重构历程

| 阶段 | 内容 | 状态 |
|------|------|------|
| P1 | JSON/协议边界收敛（`RelayJson` → `relay/contract`） | ✅ |
| P2 | 远程 API 合同收敛（OpenAPI 中心 + 四端 drift test） | ✅ |
| P3 | 模块边界治理（`verifyModuleBoundaries` 固化） | ✅ |
| P4 | Compose UI 大文件拆分 | ✅ |
| P5 | 日志系统收敛（`LogLevel`/`LogRoute`/`LogEvent`/`LogSink`） | ✅ |
| P6 | 桌面端独立运行（SQLite Store、双向配置同步、本地服务与管理 UI） | ✅ |
| P7 | Kotlin Multiplatform 化（`relay/contract`、`relay/sender/api`、`policy`、`relay/net`、`relay/engine:api`、`desktop:core`、`desktop/data` 迁到 commonMain/源集布局；sender 可移植逻辑下沉，`Sender`/`Rule` 等 Parcelize 入口留在 androidMain） | ✅ |
| P8 | 桌面新轨接线（`:desktop` 经 `DesktopLocalRuntime` 组合根接入 `desktop/core`、`desktop/data`，store/sync/导入测试纳入应用构建） | ✅ |
| P9 | `relay/engine` KMP 化（`ForwardFilterEngine`/`NotifyRoutingResolver` 进 commonMain，路由改为对 `SenderIdentity` 泛型；`ForwardFilterEngineTest`/`NotifyRoutingResolverTest` 从 `runtime` 迁到 `:relay:engine:jvmTest`，纳入 CI KMP 桶） | ✅ |
| P10 | `relay/matrix-e2ee` KMP 化（`MatrixE2eeSendPolicy` 的纯决策、`RoomCryptoState`、`MatrixE2eeHostAccess` 进 commonMain，Matrix SDK 三件套留 androidMain；`src/test` 的 8 个测试迁到 `:relay:matrix-e2ee:jvmTest` 并纳入 CI KMP 桶） | ✅ |

## 平台兼容性：Android 17 (API 37)

| 等级 | 问题 | 状态 |
|------|------|------|
| 🔴 严重 | `SMS_RECEIVED_ACTION` 对 OTP 施加 3 小时延迟。Xposed hook 可能不受限，需实测。 | 待验证 |
| ⚠️ 高 | 应用内存限制（基于设备 RAM）。 | 待验证 |
| ⚠️ 中 | PendingIntent mutability 显式声明。 | 已合规 |
| ⚠️ 中 | `MODE_WORLD_READABLE` 在 targetSdk 37 抛异常。 | 已合规 |
| ⚠️ 中 | 后台音频 API 调用静默失败。项目未使用后台音频。 | 无需修改 |
| ⚠️ 低 | 隐式 URI 授权限制（Android 18 预告）。 | 无需修改 |
| ⚠️ 低 | 每应用密钥库限制。 | 无需修改 |

## 已知技术债

1. `hook/entry`（11 处）和 `relay/android/DBProvider`（13 处）的 `runBlocking` 受 Android API 约束（Xposed 无协程基础设施、ContentProvider 同步接口），属可接受兼容。
2. 前端共享层是源码目录复用而非独立 package，新增共享逻辑需同步测试覆盖。
3. Android 17 OTP 广播延迟与内存限制待设备实测。

## 后续开发约束

1. 新运行时规则 → `runtime/domain` 或 `relay/engine`，不落 `app`/`mobile/ui`。
2. 新跨进程入口 → `runtime/platform`。
3. 新设置页 → `SettingsRepository` + contract snapshot/update。
4. 不新增 `legacy`/`forwarder` 目录（`verify_module_boundaries.sh` 守护）。
5. 新 sender → `relay/sender`，通过 `relay/engine/api` 暴露给 runtime。
6. `xpbridge/core` 新增内容优先 DTO/facade 签名，实现放 `runtime`/`relay/android`。
7. `:runtime` 新入口用 `RuntimeDependencies`，不绕过 Koin 边界。
8. 新远程 API 必须同步 OpenAPI + 四端 drift test。
9. sender schema 变更必须重新生成 `senderSchemas.json`。
10. KMP 模块源码必须放 `src/<源集>/kotlin/`，不放 `src/main`、`src/test`（遗产目录不参与编译）。
11. 平台专属入口放对应 sourceSet 并复用 commonMain 实现，commonMain 只保留可共享纯逻辑。
12. 桌面新轨不引入 `:magisk-ui-kit`，直接使用 Compose Multiplatform Material 3 叶子组件。
13. KMP 模块的测试一律放 `src/jvmTest/kotlin/`，并把对应 `:<模块>:jvmTest` 写入 `scripts/config/android-test-tasks.json` 的路径规则；否则测试不进 CI（`relay/engine` 的两个引擎测试就曾在 `runtime` 的 `src/test` 里长期无人执行）。

## Storage entity contract (2026-10-26)

The smscode-core db entities double as the cross-surface domain model shared
with XposedSmsCode ( implements ).
Mobile UI may therefore hold entity types, with one enforced boundary: no
 imports in mobile UI (verify_module_boundaries.sh). The
long-term direction is migrating consumers to the  record
interfaces - an smscode-core change to co-design with XSC, not a UI-side
mapping layer.
