# 信驿 Relay

<div align="center">
    <a href="https://play.google.com/store/apps/details?id=io.github.magisk317.xinyi.relay">
        <img src="https://img.shields.io/badge/Get%20it%20on-Google_Play-00C853?style=for-the-badge&logo=googleplay&logoColor=white" alt="Get it on Google Play" height="40"/>
    </a>
    <a href="https://github.com/magisk317/xinyi-relay/releases">
        <img src="https://img.shields.io/badge/Get%20it%20on-GitHub-181717?style=for-the-badge&logo=github&logoColor=white" alt="Get it on GitHub" height="40"/>
    </a>
    <a href="https://gitlab.com/magisk3171/xinyi-relay/-/releases">
        <img src="https://img.shields.io/badge/Get%20it%20on-GitLab-FC6D26?style=for-the-badge&logo=gitlab&logoColor=white" alt="Get it on GitLab" height="40"/>
    </a>
</div>

<div align="center">

<!-- badges:platform:start -->
[![GitLab](https://img.shields.io/badge/GitLab-magisk3171/xinyi--relay-FC6D26?style=flat-square&logo=gitlab&logoColor=white)](https://gitlab.com/magisk3171/xinyi-relay) [![CI](https://img.shields.io/gitlab/pipeline-status/magisk3171%2Fxinyi-relay?branch=beta&style=flat-square&logo=gitlab&label=CI)](https://gitlab.com/magisk3171/xinyi-relay/-/pipelines?ref=beta) [![Latest Release](https://img.shields.io/gitlab/v/release/magisk3171%2Fxinyi-relay?include_prereleases&style=flat-square&logo=gitlab)](https://gitlab.com/magisk3171/xinyi-relay/-/releases) [![License](https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square)](LICENSE)
<!-- badges:platform:end -->

<!-- badges:tech:start -->
[![Kotlin](https://img.shields.io/badge/Kotlin-2.5.20--Beta1-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org) [![Java](https://img.shields.io/badge/Java-27%2B-E76F00?style=flat-square&logo=openjdk&logoColor=white)](https://openjdk.org) [![Jetpack Compose](https://img.shields.io/badge/Jetpack_Compose-BOM_2026.12.01-4285F4?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/jetpack/compose) [![Gradle](https://img.shields.io/badge/Gradle-9.10.0--milestone--3-02303A?style=flat-square&logo=gradle&logoColor=white)](https://gradle.org) [![AGP](https://img.shields.io/badge/AGP-9.6.0--rc01-3DDC84?style=flat-square&logo=gradle&logoColor=white)](https://developer.android.com/studio/releases/gradle-plugin) [![Min SDK](https://img.shields.io/badge/Min_SDK-28-brightgreen?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/about/versions) [![Target SDK](https://img.shields.io/badge/Target_SDK-38-blue?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/about/versions) [![Xposed API](https://img.shields.io/badge/Xposed_API-102-orange?style=flat-square)](https://github.com/libxposed/api) [![Telegram](https://img.shields.io/badge/Telegram-Group-2CA5E0?style=flat-square&logo=telegram&logoColor=white)](https://t.me/+NR2QaQ4dlEgxYmNl)
<!-- badges:tech:end -->

</div>

信驿 Relay 是一个面向 Xposed/LSPosed 的消息转发与验证码自动填写工具，支持短信、应用通知、来电等来源的统一处理。

[English Version](./README-EN.md)

## 架构

项目当前由三大部分组成：

- 手机端 (Android)：负责本地事件采集、验证码解析、自动输入与 Xposed Hook
- 服务端 (Backend)：负责多设备绑定、配置快照、记录上报与云端 Web 控制台
- 桌面端 (Desktop)：跨平台桌面管理工具，内建本地 SQLite 数据库，支持独立离线运行与云端同步

旧内嵌 WebUI 已退出 Android 主运行链，当前正式架构为 `Android Agent + Backend / Desktop` 协同工作。

# 应用截图
<img src="./docs/assets/common/01.png" width="720"/>

# 交流与反馈
- [Telegram Group](https://t.me/+NR2QaQ4dlEgxYmNl)


## 手机端

手机端是一个运行时自适应的 Android Agent：检测到有效 Xposed/LSPosed runtime 时进入
Enhanced 模式；没有 Xposed 时使用系统 API 进入 Standard 模式。两种模式使用同一个 APK、
应用身份、数据库和配置。

### 安装与使用
1. 安装信驿 Relay：
   - GitLab Release：提供 APK 下载
   - Google Play：提供商店分发
2. Standard 模式按需授予当前发行包实际声明的短信、彩信、通话或通知监听权限；拒绝某一
   权限只会停用对应能力。
3. 如需 Hook 拦截、系统级短信阻断和 Hook 保活等 Enhanced 能力，再选择 Root 设备并在
   LSPosed/Xposed 中激活模块；不需要改装另一个 lite APK。
   模块使用动态作用域：请在 LSPosed 中为本模块勾选需要接管的进程；应用内“高级 → 运行诊断”
   会列出当前设备建议勾选的清单，并显示 system_server 是否已加载本模块。
4. 在应用内配置转发通道、路由规则、拦截策略与验证码功能。

### 兼容性
- 最低 Android 9.0（API 28）。
- 适用于偏原生系统，第三方深度定制 Rom 可能存在兼容性差异。

### 主要能力
- 短信转发：按规则转发验证码短信与普通短信
- 应用通知转发：按应用维度绑定转发通道
- 来电信息转发：提取并转发来电相关信息
- 全局/应用级转发过滤：关键词、来源、优先级等策略控制
- 验证码自动解析、复制与自动填写
- 验证码规则：内置官方只读规则、远程刷新缓存与用户自定义规则分层合并
- 记录与备份：支持导出/导入配置与历史记录

### 工作模式边界

- Enhanced/Standard 是运行时状态，不是 Play/GitHub/E2EE 等发行 flavor。
- Xposed service bind/died 后会立即重新解析模式并协调 Standard 前台服务与通话监听。
- 安装/更新后的电话进程重启只在 Xposed service 成功绑定后请求；普通 Standard 启动不会
  探测 Root 或重启电话/MMS 进程。
- Standard 常驻服务使用 `remoteMessaging` 前台服务类型，可从开机广播恢复且不受
  Android 15 `dataSync` 的累计时限约束。
- Standard MMS 由 APK 内置的有界 Notification.ind metadata parser 解析，不依赖隐藏系统类；
  通话结束补全只在号码缺失且有通话记录权限时做有限、可取消的延迟查询。
- Google Play 按 manifest 合规保留通知监听等 Standard 子集；GitHub 发行可按用户授权启用
  更完整的短信、彩信和通话能力。



## Backend

Backend 是信驿 Relay 的自建远程控制面，默认部署模式为“本地优先、保留公网能力”。

### 组成
- Go API
- PostgreSQL
- Caddy
- Web 控制台

### 默认部署方式
- Docker Compose 默认直接拉取 Docker Hub 镜像 `docker.io/alpha317/xinyi-relay-backend:beta`
- Android Agent、Web 与 Desktop 共享同一套 Backend API
- 本地 HTTPS 使用 Caddy `tls internal`，可通过用户证书接入 Android Agent

### 入口文档
- [Backend 使用说明](backend/README.md)
- [Backend API 概览](backend/API_OVERVIEW.md)
- [远程架构](docs/ARCHITECTURE.md)
- [桌面端架构与能力文档](docs/DESKTOP.md)

### 日志位置

Backend 和 Desktop 都支持日志文件输出，便于问题排查：

- **Backend Docker**：`backend/logs/backend.log`（需在 `.env` 中配置 `RELAY_LOG_FILE`）
- **Desktop**：
  - macOS：`~/Library/Logs/io.github.magisk317.relay.desktop/`
  - Windows：`%APPDATA%\io.github.magisk317.relay.desktop\logs\`
  - Linux：`~/.local/share/io.github.magisk317.relay.desktop/logs/`

详见各组件的 README 文档。

#### App 端（Android）

App 侧的运行时日志不以明文文件长期落盘，排查时按以下方式取得：

- **正式版**：不打 verbose/debug 日志，设置里不显示「日志导出」「保留天数」「清理日志」入口（仅保留统计开关），release 不注册导出入口与导出回调，导出链路在正式版不可达。
- **Debug 构建（含 CI 产出的 debug 包）**：日志区完全可用，可直接导出 `xinyi_logs_<时间戳>.zip`。
- **导出前提**：需要 root 权限（归档含 `/data/adb/lspd/log` 等模块日志目录），非 root 设备会在选择保存位置前被拦截。
- **保留天数**：默认 2 天，最小值 1，可在设置中调整。

## 桌面端 (Desktop)

桌面端是基于 Kotlin Multiplatform + Compose Multiplatform 构建的跨平台管理应用（当前发布 Linux x64 / arm64 包）。它不再仅是 Backend 的外壳，而是**全功能客户端**，支持以下三种运行模式：

- **Local（本地模式）**：完全离线运行，使用自带的内置 SQLite 数据库管理设备、配置与历史记录，最大程度保护隐私。
- **Remote（远程模式）**：作为传统的控制台端，直接连接并管理你的独立 Backend 云端实例。
- **Hybrid（混合模式）**：以本地极速响应为主，需要时通过 Sync 协议与 Backend 实例进行双向数据同步。

## Desktop Release 说明

- Desktop Release 当前提供 Linux x64 与 arm64 的 deb 安装包，另附同架构的 uber jar（免安装形态，`kmp-` 前缀资产）。
- 桌面端没有自动更新器，升级需要手动下载新版本安装包。
- 登录凭据保存在系统钥匙串（Linux 走 `secret-tool`），不在配置文件里落明文。

欢迎反馈，欢迎提出意见或建议。



# 文档
- [更新日志 (Changelog)](docs/CHANGELOG.md)
- [自定义消息广播接口 (Custom Broadcast)](modules/runtime/README.md)
- [系统与代码库架构](docs/ARCHITECTURE.md)
- [Backend 使用说明](backend/README.md)
- [Backend API 概览](backend/API_OVERVIEW.md)
- [隐私政策 (Privacy Policy)](docs/PRIVACY.md)
- [赞助与捐赠 (Donations)](docs/DONATIONS.md)

CI 公共逻辑来自 `magisk-ci-toolkit`：GitLab include、作业变量与本地/GitHub resolver 固定到
同一不可变提交并使用 exact fetch；父仓默认不得回退到浮动 `main`。

# 感谢
- [XposedSmsCode](https://github.com/tianma8023/XposedSmsCode)
- [LSPosed API](https://github.com/libxposed/api)
- [SmsForwarder](https://github.com/pppscn/SmsForwarder)
- [NekoSMS](https://github.com/apsun/NekoSMS)
- [Material Dialogs](https://github.com/afollestad/material-dialogs)
- [EventBus](https://github.com/greenrobot/EventBus)
- [Room](https://developer.android.com/training/data-storage/room)
- [Kotlin Serialization](https://github.com/Kotlin/kotlinx.serialization)
- [Kotlin Coroutines](https://github.com/Kotlin/kotlinx.coroutines)
- [Material Design 3](https://m3.material.io/)
- [Jetpack Compose](https://developer.android.com/jetpack/compose)


# 协议
所有源码遵循 [GPLv3](https://www.gnu.org/licenses/gpl-3.0.txt) 协议。

# 赞助与捐赠
如果本项目对你有帮助，欢迎支持开发者。你的支持会直接用于项目维护与持续迭代。

赞助名单与说明请见：[赞助与捐赠文档](docs/DONATIONS.md)。

| 支付宝收款码 | 微信赞赏码 | 微信收款码 |
| :---: | :---: | :---: |
| ![Alipay](./art/sponsorship/alipay.png) | ![WeChat Appreciation](./art/sponsorship/wx.png) | ![WeChat Collect](./art/sponsorship/wx_collect.png) |

# Star History
![Star History Chart](https://api.star-history.com/svg?repos=magisk317/xinyi-relay&type=Date)
