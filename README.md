<p align="center">
  <img src="docs/assets/icon.png" width="112" alt="用量管家 UsageGuard 图标">
</p>

<h1 align="center">用量管家 · UsageGuard</h1>

<p align="center">本地优先的 Android 用量、权限与隐私监控工具</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-v2.7.2-2F6BFF?style=flat-square" alt="当前版本 v2.7.2">
  <img src="https://img.shields.io/badge/license-PolyForm%20Noncommercial%201.0.0-orange?style=flat-square" alt="许可证 PolyForm Noncommercial 1.0.0">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square" alt="Android 8.0 及以上">
  <img src="https://img.shields.io/badge/ABI-arm64--v8a-555555?style=flat-square" alt="仅 arm64-v8a">
  <img src="https://img.shields.io/badge/privacy-local--first-00A870?style=flat-square" alt="本地优先">
</p>

<p align="center">
  <a href="#下载安装">下载安装</a> ·
  <a href="#界面速览">界面速览</a> ·
  <a href="#主要功能">主要功能</a> ·
  <a href="#模式权限与兼容性">模式与权限</a> ·
  <a href="#联网与隐私说明">隐私说明</a> ·
  <a href="#从源码构建">从源码构建</a> ·
  <a href="#常见问题">常见问题</a>
</p>

用量管家（UsageGuard）是一款本地优先的 Android 用量统计、权限与隐私监控、应用管理与电池统计工具。可以查看屏幕与后台使用时长、应用分类、权限调用和网络连接记录、隐私风险提醒、电池与耗电诊断、待机监测，以及流量和通知统计。

- **本地优先**：无账号、无云服务，监控数据只保存在本机 `usage_guard.db`。
- **基础模式无需 Root**：只需授予「使用情况访问」，即可记录屏幕使用时长、应用列表与电量统计。
- **高级模式按需增强**：需要更完整的权限调用、联网与系统历史数据时，可选 Root、无线调试或 Shizuku 通道。

> 联网仅用于检查更新与下载新版本，不会上传您的个人隐私，也不会上传手机中任何应用的使用记录、权限记录等监控数据。

## 下载安装

- **当前最新版本**：v2.7.2（versionCode 37，2027-01-01）
- **最新版 APK**：[GitHub Releases](https://github.com/xiaodong541881/UsageGuard/releases/latest)
  - 文件：`UsageGuard-v2.7.2-release.apk`
  - [直接下载 v2.7.2](https://github.com/xiaodong541881/UsageGuard/releases/download/v2.7.2/UsageGuard-v2.7.2-release.apk)
- **v2.7.2 更新重点**：屏幕使用统计按本地自然日 00:00–24:00 重新计算，今日应用排行与按小时分布保持一致；电池健康循环次数显示实际循环次数并精简文字；通知统计修复已授权却显示 0 条的问题；首页按天显示权限访问次数；待机耗电监测只保留满 10 分钟的记录并补充区间应用耗电；耗电诊断改为今日口径；常驻通知开关即时生效，关闭后通知栏与锁屏不再显示；Root 模块进程改为应用列表行样式；新增崩溃记录页，排查信息可一键复制。
- **系统要求**：Android 8.0（API 26）及以上、`arm64-v8a` 64 位设备。
- 不需要 Google 移动服务（GMS）；除检查更新/下载新版本外，其余功能不依赖联网。
- 首次打开可在「基础模式 / 高级模式」中选择：基础模式只需授予「使用情况访问」；高级模式按需再开启高级采集。

## 界面速览

<p align="center">
  <img src="docs/screenshots/01-首页概览.png" width="360" alt="首页概览：监控状态、今日统计、存储与电池状态、今日权限访问趋势">
</p>
<p align="center"><sub>首页概览 · 使用统计、存储与电池状态</sub></p>

<p align="center">
  <img src="docs/screenshots/02-电池统计.png" width="360" alt="电池统计：当前电量、电池健康、每日耗电与应用活动">
</p>
<p align="center"><sub>电池统计 · 电量、健康信息与每日耗电</sub></p>

<p align="center">
  <img src="docs/screenshots/03-记录流量.png" width="360" alt="记录与流量：区间流量合计、网络类型汇总与每小时流量趋势">
</p>
<p align="center"><sub>记录 · 流量 · 按网络类型与时段查看流量趋势</sub></p>

<p align="center">
  <img src="docs/screenshots/04-隐私风险扫描.png" width="360" alt="隐私风险扫描：敏感权限、风险等级与近 7 天后台调用次数">
</p>
<p align="center"><sub>隐私风险扫描 · 敏感权限与风险应用列表</sub></p>

<p align="center">
  <img src="docs/screenshots/05-应用档案.png" width="360" alt="应用档案：微信版本、目标 SDK、安装包、组件数量与存储占用">
</p>
<p align="center"><sub>应用档案 · 版本、安装信息、组件与存储占用</sub></p>

## 主要功能

- **使用统计**：首页概览、屏幕与后台使用时长、启动次数、按小时分布、应用排行与分类统计；屏幕使用按本地自然日 00:00–24:00 统计，今日只统计到当前时间。
- **隐私与权限**：21 类权限分类、权限调用/联网/异常事件时间线、隐私风险扫描与风险分规则说明。
- **电池与待机**：电池健康（循环次数显示实际循环次数）、每日耗电（按掉电时段累计，纯充电日显示 0%）、逐应用耗电（双口径）、耗电诊断（今日耗电增量）、待机监测（满 10 分钟记录与区间应用耗电）与 Root 模块只读扫描。
- **应用管理与存储**：应用档案、组件、签名证书、原生库、系统管理入口，以及应用存储占用与清理。
- **流量与通知**：按全部 / Wi-Fi / 移动网络统计上传、下载和合计流量，查看时段趋势与通知次数排行；通知统计只统计其他应用的通知。
- **提醒与目标**：每日屏幕时长、夜间使用、连续使用休息、新装应用、异常耗电、存储、流量与电量提醒设置。
- **其他**：实时监控、检查更新、浅色/深色模式、语言设置、崩溃记录（关于本应用内查看与一键复制）、关于与赞赏作者。

<details>
<summary><b>展开全部功能说明</b></summary>

### 使用统计

- **首页概览**：使用总时长、权限调用次数、风险应用数量、存储占用、电池状态、今日使用趋势与最近活动。
- **应用统计**：按今天 / 本周 / 本月查看屏幕与后台使用情况、启动次数、按小时分布、应用排行与分类详情；屏幕使用严格按本地自然日 00:00–24:00 统计，今日应用排行与按小时分布保持一致。
- **应用分类**：提供 16 类应用分类与分类详情分布条形图；自动归类优先使用本地规则与系统信息，支持手动分类与分类管理（开关即时生效）；系统组件与系统模块默认归入「系统」；新装应用本地未能自动识别分类时，在首页顶部提示前往处理。

### 隐私与权限

- **权限分类与记录**：21 类权限分类与分类详情搜索，查看权限调用、网络连接与异常事件时间线。
- **隐私风险扫描**：按已声明敏感权限列出风险等级与说明，并补充近 7 天调用次数和风险分。
- **风险分说明**：应用内提供风险分计算规则说明，方便理解各项风险来源。

### 电池与待机

- **电池统计**：电量与充电状态、电池健康信息、循环次数、温度、电压与容量信息、每日耗电。
- **逐应用耗电**：支持「自上次充满 / 自上次拔电」两套统计口径；提供耗电诊断与待机耗电监测。
- **Root 模块扫描**：Root 可用时可只读扫描相关模块信息。

### 应用管理与存储

- **应用档案**：应用详情、应用组件、签名证书、原生库、目标 SDK、安装包与安装来源等信息。
- **管理与分身应用**：应用页支持查看其他用户 / 分身应用与全量包拆分；Root 可用时可直接以 Root 执行停用 / 启用 / 卸载，系统应用需勾选风险确认。
- **存储占用**：查看用量管家自身存储占用，以及全机应用占用列表与详情，支持按需清理。

### 流量与通知

- **流量统计**：按全部 / Wi-Fi / 移动网络汇总上传、下载与合计；切换网络类型时同步查看对应的小时 / 每天 / 每周趋势图。
- **通知统计**：按今天 / 本周 / 本月 / 总共统计通知次数最多的应用，需要授予通知使用权；未授权时会显示未授权引导，不会用 0 代替真实数据。

### 提醒与目标

- 可设置每日屏幕时长目标、夜间使用、久未使用、连续使用休息、新装应用安全提示、异常行为、异常耗电、存储空间、流量与电量提醒。
- 所有提醒/目标默认关闭，开启后给出推荐值并可修改；配置仅保存在本机。
- 阈值保存在本地设置中；通知提醒在监控运行且授予通知权限后生效。现有应用级使用限额保留不变。

### 其他

- **实时监控**：通过 Root、无线调试或 Shizuku 通道启动 shell 身份探针，采集权限调用事件。
- **检查更新**：设置 → 关于 → 检查更新；自动检查更新默认开启，可在关于页关闭；下载新版本后调起系统安装确认（不静默安装）。
- **界面与关于**：浅色极简与深色模式；语言页当前提供跟随系统与简体中文（English 暂不可用）；包含功能介绍、更新日志、崩溃记录、项目地址、赞赏作者、联系作者、许可协议与第三方许可。

</details>

## 模式权限与兼容性

基础功能使用 Android 标准接口；实时监控等进阶功能依赖系统权限或外部通道：

| 模式 / 通道 | 要求 |
|---|---|
| **基础模式（默认选中）** | 仅需「使用情况访问」，无需 Root、无线调试或 Shizuku，即可记录屏幕使用时长、应用列表与电量统计；仅高级采集可用的统计项置灰显示「不可用」且不可点击 |
| **高级模式（推荐）· Root** | 手机已 Root（Magisk / KernelSU / SukiSU 等），并在 Root 管理器中授权本应用 |
| **高级模式 · 无线调试** | Android 11+ 的开发者选项 → 无线调试，配对一次后免 Root 使用，推荐 |
| **高级模式 · Shizuku** | 另行安装并启动 Shizuku 应用，然后在本应用中授权 |

高级模式可在「设置 → 高级采集设置」中统一选择通道、按步骤开启与停止；停止后回到基础模式并保留上次通道配置。

### 权限用途

| 权限 / 访问 | 用途 |
|---|---|
| 使用情况访问（`PACKAGE_USAGE_STATS`） | 读取屏幕与后台使用时长、启动次数等基础统计，需要在系统设置中手动授予 |
| `QUERY_ALL_PACKAGES` | 读取已安装应用列表、应用标签与系统应用判断 |
| `POST_NOTIFICATIONS` | 监控状态常驻通知与提醒通知（Android 13+ 需授权） |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | 待机耗电监测常驻服务；关闭常驻通知开关后退出前台、不显示任何常驻通知 |
| `RECEIVE_BOOT_COMPLETED` | 受设置页开关控制，开机后恢复监控 |
| `INTERNET`、`ACCESS_NETWORK_STATE`、`ACCESS_WIFI_STATE`、`CHANGE_WIFI_MULTICAST_STATE` | 检查更新与下载新版本、识别网络类型用于流量统计，以及无线调试配对 |
| `REQUEST_INSTALL_PACKAGES` | 下载更新后调起系统安装确认页，不会静默安装 |
| `DOWNLOAD_WITHOUT_NOTIFICATION` | 更新包静默下载，避免重复显示系统下载通知 |
| `WRITE_EXTERNAL_STORAGE`（仅 Android 8–9） | 将赞赏码保存到本地相册 |
| `moe.shizuku.manager.permission.API_V23` | 仅在使用 Shizuku 通道时申请 |

### 兼容性

- 主要真机验证环境：小米 HyperOS / Android 17；Android 8.0+ 的 64 位 Android 设备做了系统 API 兼容处理（旧设备真机表现欢迎反馈）。
- 不同厂商可能限制后台运行，或改写 `dumpsys` 输出格式；逐应用耗电、系统历史等深度数据在不同品牌上的完整度可能不同。
- 纯血 HarmonyOS NEXT 与 iOS 无法安装 Android APK。
- 界面主要针对竖屏手机设计；平板、折叠屏、横屏与极端大字体下未做专门适配。

## 联网与隐私说明

- 联网仅用于检查更新与下载新版本（GitHub Releases）；不接入统计 SDK 或广告 SDK，不内嵌访问令牌。
- 自 v2.7.0 起已移除联网自动分类功能，不会访问第三方页面查询应用分类，也不会上传应用列表、使用记录、权限记录等任何信息；已有分类仅保存在本机。
- `INTERNET` 权限仅用于检查更新与下载新版本；`REQUEST_INSTALL_PACKAGES` 仅用于下载完成后调起系统安装确认页，不会静默安装。
- 数据保存在本机 `usage_guard.db`，卸载应用即清除；不会上传您的个人隐私或监控数据。
- 本仓库不包含发布签名密钥、`keystore.properties`、`local.properties` 或构建产物 APK；APK 仅通过 GitHub Releases 发布。

## 从源码构建

用 Android Studio 打开 `AndroidApp` 目录，或使用 Gradle 命令行：

```powershell
cd AndroidApp
.\gradlew.bat :app:assembleDebug
```

环境要求：

- JDK 21
- Android SDK 36（compileSdk / targetSdk 36，minSdk 26）
- NDK 28.2.13676358（用于编译 `libusageguard_shell.so`）
- Gradle wrapper 8.13 / Android Gradle Plugin 8.9.0
- 仅打包 `arm64-v8a`

Release 构建需要自行创建签名密钥并在 `AndroidApp/keystore.properties` 中配置；仓库不提供发布密钥。

## 常见问题

**不 Root 能用哪些功能？**

可以。基础模式只需授予「使用情况访问」，即可记录屏幕使用时长、应用列表与电量统计，无需 Root、无线调试或 Shizuku。需要更完整的权限调用、联网与系统历史数据时，再按需开启高级模式。

**为什么部分统计项显示「不可用」？**

这些统计项依赖高级模式的采集数据。当前处于基础模式或高级采集已停止时，应用会直接置灰显示「不可用」，不会用 0 或其他估算值代替真实数据。

**数据会上传到服务器吗？**

不会。监控数据只保存在本机数据库；联网仅用于访问 GitHub Releases 检查与下载更新。

**为什么不同手机的耗电或系统历史数据完整度不同？**

不同厂商可能限制后台运行，或改写 `dumpsys` 输出格式；逐应用耗电、系统历史等深度数据在不同品牌和系统版本上的完整度可能不同。

**如何检查更新或清除数据？**

在「设置 → 关于 → 检查更新」中检查新版本；应用不会静默安装，下载后会调起系统安装确认。卸载应用即可清除本机数据库与设置。

**支持平板、折叠屏或横屏吗？**

目前主要针对竖屏手机设计，平板、折叠屏、横屏与极端大字体下未做专门适配。

## 第三方组件

应用仅在采集探针部分（`core:adb`、`core:probe`）包含基于 Apache-2.0 协议的开源组件，其余界面、设置分组、首页布局和功能均为独立开发；相关许可证文件保留在 `AndroidApp/core/adb/src/main/assets/licenses/` 中。Shizuku API、Conscrypt、BoringSSL、Android NDK、AndroidX、Jetpack Compose、Kotlin/kotlinx.coroutines、JSON 等依赖遵循各自的开源许可证；应用内「关于 → 第三方许可」可离线查看详情。

## 版本日志

- 最新版本说明：[releases/LATEST.md](releases/LATEST.md)
- 历史版本日志：`releases/v版本号/CHANGELOG.md`
- GitHub 发布记录：[Releases](https://github.com/xiaodong541881/UsageGuard/releases)

## License

本项目源码采用 [PolyForm Noncommercial License 1.0.0](LICENSE) 非商业许可，`Copyright (c) 2026 xiaodong541881`：

- 允许个人学习、研究、测试、爱好项目及学校、公益组织等非商业用途；
- 允许为非商业目的修改和分发，但需保留许可证和版权声明；
- 禁止将本项目用于任何商业用途；
- 如需商业使用，须另行取得版权所有者书面授权；
- 第三方组件遵循其各自许可证。
