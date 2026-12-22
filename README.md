# 轻捏气泡（PinchBubble）

> 面向 Android 16 / 17 的轻量级三指与四指气泡模式切换 LSPosed 模块（Modern Xposed API 102）

- [GitHub 仓库](https://github.com/LntanoMinecraft/PinchBubble)
- [Releases 下载](https://github.com/LntanoMinecraft/PinchBubble/releases)
- [Actions 云编译](https://github.com/LntanoMinecraft/PinchBubble/actions)
- [GPL-3.0 许可证](https://github.com/LntanoMinecraft/PinchBubble/blob/main/LICENSE)

## 项目简介

**轻捏气泡（PinchBubble）** 是一款从 [Pixel-Plugin-Tuner](https://github.com/sakurakingfifth-debug/Pixel-Plugin-Tuner) 独立提取并重构的轻量级 LSPosed 模块，基于 Modern **libxposed API 102** 构建。

在屏幕任意位置使用 **三指或四指向内收拢**，即可将当前前台应用直接转入系统应用气泡模式（Bubble Mode）；展开气泡后使用 **三指或四指向外张开**，即可退出气泡模式并恢复全屏显示。模块仅锁定 `com.android.systemui` 单一作用域，剥离了与手势无关的所有功能与重型依赖，Release 安装包仅约 **2.4 MB**。

## 核心特性

| 模块 | 说明 |
| :--- | :--- |
| **三指 / 四指双模触发** | 同时支持 3 指与 4 指收拢进气泡、张开回全屏；4 指依次落屏（3 → 4）且尚未触发时平滑重锚定至 4 指起始半径；任意抬手（含 4 → 3 释放）或取消即刻复位，杜绝抬手误触与 2 指缩放/3 指平行滑屏冲突 |
| **纯 `com.android.systemui` 单作用域** | `staticScope=true` + `exceptionMode=protective`，不注入 `system_server`，也不注入任何第三方应用或游戏进程 |
| **防卡开机与零阻塞热路径** | 入口 `onPackageReady` 仅挂极轻捕获点（`< 10 ms`）；`InputMonitorCompat`、默认桌面解析与 `RemotePreferences` 统一延后 **12 秒**于 `MIN_PRIORITY` 守护线程异步装配；120Hz 触摸热路径零对象分配、零磁盘与 IPC IO；气泡状态操作统一派发至 `wmshell.main` 线程执行 |
| **内置防误触与自定义排除列表** | 内置永久排除默认桌面（Launcher）、`com.android.systemui` 与模块自身；支持锁屏自动忽略及通过底部抽屉按图标搜索或手动添加排除包名（免 `QUERY_ALL_PACKAGES`） |
| **实时状态与精简日志** | 按需向 `SystemUI` 发送单次有序广播探针（零后台轮询），展示 `BubbleController`、`InputMonitorCompat`、`RemotePreferences` 就绪状态及最近 30 条事件/异常日志（支持一键复制/清空） |
| **MD3 Expressive 极简界面** | 单页设置 + 独立关于页，遵循 Material Design 3 Expressive 无描边阶梯表面规范，支持动态取色、7 色内置色盘、3 段式深浅色切换、`Google Sans Flex` 字体与中英文双语即时切换 |

## 是否需要 Root 权限？

- **核心功能完全免 Root**：三指/四指手势监听、进入/退出气泡模式、全部设置项实时同步（基于 `libxposed API 102` `RemotePreferences`）、排除列表与日志诊断均**不需要 Root / `su` 权限**，也不申请 `INTERNET`、`WRITE_SECURE_SETTINGS`、`QUERY_ALL_PACKAGES`、无障碍或悬浮窗权限。
- **「一键重启系统界面」为可选 Root 能力**：仅在用户手动点击状态卡上的「重启系统界面」并二次确认时，才会调用一次 `su -c` 重启 `com.android.systemui`；应用启动时**绝不会**静默检测或请求 Root。未取得 Root 或拒绝授权时，会友好降级提示前往 LSPosed 管理器中重启系统界面。

## 系统要求与使用步骤

- **目标系统**：Android 16 / 17（API 35–37，推荐 Pixel 设备及支持原生 App Bubbles 的类原生系统）
- **框架环境**：支持 **Modern libxposed API 102** 的 LSPosed 框架

1. 前往 [GitHub Releases](https://github.com/LntanoMinecraft/PinchBubble/releases) 下载最新 APK（或在 [Actions](https://github.com/LntanoMinecraft/PinchBubble/actions) 中获取最新构建产物）并安装。
2. 打开 **LSPosed 管理器** → 启用 **「轻捏气泡」** → 确认作用域仅勾选 **`系统界面（com.android.systemui）`**。
3. 点击应用内状态卡的 **「重启系统界面」**（可选 Root），或在 LSPosed 管理器中重启 `com.android.systemui`（也可直接重启设备），等待约 **12 秒**完成延迟挂载。
4. 打开「轻捏气泡」，确认顶部状态卡显示：**已激活 · 气泡控制器就绪 · 输入监听就绪 · 配置已同步**。
5. 打开任意普通应用，使用 **三指或四指向内收拢** 即可进入气泡模式；展开气泡后 **三指或四指向外张开** 即可恢复全屏。

## 自编译与 GitHub Actions 工作流

### 本地编译（需要 JDK 21）

```bash
# 运行全部 JVM 单元测试
./gradlew testDebugUnitTest --no-configuration-cache

# 编译 Debug APK
./gradlew assembleDebug --no-configuration-cache

# 编译并压缩 Release APK（无正式密钥时自动回退使用本地 debug.keystore）
./gradlew assembleRelease --no-configuration-cache
```

### GitHub Actions 云端自编译与双轨发版

本仓库内置 [`.github/workflows/android-ci.yml`](.github/workflows/android-ci.yml)，已支持以下触发方式：

- **自动 Debug 构建**：向 `main`、`feat/**`、`fix/**`、`chore/**` 推送或发起 PR 时自动运行单测并上传 `PinchBubble-debug-<run_number>` 构建产物；
- **手动触发（`workflow_dispatch`）**：进入 **Actions → Android CI → Run workflow**，可按需选择 `build_type`（`both` / `release` / `debug`）与可选 `release_version`（例如 `1.0.1`），直接下载自编译的 Debug / Release APK（若未配置正式签名 Secrets，手动触发的 Release 包将自动使用临时调试密钥签名兜底）；
- **正式 Release 双轨发版**：在 GitHub 发布 `v*` 标签的 Release 时，自动以 `tag_name`（去除前缀 `v`）覆写 `versionName`，编译正式签名包 `PinchBubble-<tag>-release.apk` 并挂载至 Release 附件。

如启用正式签名发版，请在仓库 **Settings → Secrets and variables → Actions** 中配置以下 4 个 Secrets：

| Secret 名称 | 说明 |
| :--- | :--- |
| `SIGNING_KEY_BASE64` | 正式 `.jks` / `.keystore` 文件的 Base64 编码字符串 |
| `SIGNING_STORE_PASSWORD` | Keystore 仓库密码 |
| `SIGNING_KEY_ALIAS` | 签名密钥别名 |
| `SIGNING_KEY_PASSWORD` | 签名密钥密码 |

## 致谢（Acknowledgements）

- 特别感谢 **[sakurakingfifth-debug](https://github.com/sakurakingfifth-debug)** 及开源项目 **[Pixel-Plugin-Tuner](https://github.com/sakurakingfifth-debug/Pixel-Plugin-Tuner)** —— 本项目的手势交互灵感、基于 `InputMonitorCompat` 监听全局触控以及调用 WM Shell `BubbleController` / `BubbleData` 实现应用气泡模式进入与退出的核心技术思路源自该仓库。
- 感谢 **[libxposed](https://github.com/libxposed)** 团队提供的 Modern Xposed API 102 与 `RemotePreferences` 服务。

## 项目信息

- **应用名称**：轻捏气泡（PinchBubble）
- **应用包名**：`com.lntano.pinchbubble`
- **项目主页**：[https://github.com/LntanoMinecraft/PinchBubble](https://github.com/LntanoMinecraft/PinchBubble)
- **维护者**：[LntanoMinecraft](https://github.com/LntanoMinecraft) · [酷安主页（UID 34054336）](https://www.coolapk.com/u/34054336)

## 开源许可证

Copyright (C) 2026 LntanoMinecraft

本项目采用 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 协议开源。你可以在遵守 GPL-3.0 条款的前提下自由使用、修改与分发，分发修改版本时需同步开放对应源代码。
