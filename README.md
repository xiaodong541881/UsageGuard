# 用量管家（UsageGuard）

一款本地优先的 Android 用量、权限与隐私监控工具：查看应用使用时长、权限调用记录、应用档案、逐应用耗电与电池统计，并支持在授权后开启实时监控。监控数据只保存在本机；联网仅用于检查更新和下载新版本。

> 无账号、无云服务；应用仅访问 GitHub Releases 检查与下载新版本，不会上传您的个人隐私，也不会上传手机中任何应用的信息（包括应用列表、使用记录、权限记录等）。

## 下载安装

- **最新版 APK**：[GitHub Releases](https://github.com/xiaodong541881/UsageGuard/releases/latest)（v1.11.0 文件名：`UsageGuard-v1.11.0-release.apk`，也可[直接下载](https://github.com/xiaodong541881/UsageGuard/releases/download/v1.11.0/UsageGuard-v1.11.0-release.apk)）
- **测试版 APK**：[v1.11.1-beta.1 预发布](https://github.com/xiaodong541881/UsageGuard/releases/tag/v1.11.1-beta.1)（文件名：`UsageGuard-v1.11.1-beta.1-release.apk`；测试版需手动下载安装，不会通过应用内自动检查推送）
- **系统要求**：Android 8.0（API 26）及以上、`arm64-v8a` 64 位设备
- 不需要 Google 移动服务（GMS）；除检查/下载更新外，其余功能不依赖联网
- 安装后首次打开可在「基础模式 / 高级模式」中选择：基础模式只需授予「使用情况访问」，无需 Root 即可记录屏幕使用时长、应用列表与电量统计；高级模式按需再开启高级采集

## 主要功能

- **首页概览**：使用总时长、权限调用次数、风险应用数量、今日使用趋势与最近活动
- **应用统计**：按今天 / 本周 / 本月查看屏幕与后台使用情况、启动次数、按小时分布、应用排行与分类详情
- **电池统计**：电量与充电状态、健康信息、每日耗电、应用电池用量；支持「自上次充满 / 自上次拔电」两套统计口径
- **应用详情与档案**：权限明细、风险分账单、应用组件、存储占用、签名证书、原生库等信息
- **记录**：权限调用、网络与异常事件时间线，按应用 / 分类筛选，21 类权限分类与分类详情搜索，支持事件详情
- **实时监控**：通过 Root、无线调试或 Shizuku 通道启动 shell 身份探针，采集权限调用事件
- **隐私与权限管理**：隐私仪表盘、应用敏感权限、系统历史、权限一键管理等
- **检查更新**：设置 → 关于 → 检查更新；自动检查更新默认开启，每天第一次回到前台检查一次，可在关于页关闭；下载新版本后调起系统安装确认（不静默安装）
- **许可与关于**：功能介绍、更新日志、项目地址、许可协议（PolyForm Noncommercial 1.0.0）、第三方许可与开发者信息

## 权限与兼容性说明

基础功能使用 Android 标准接口；实时监控等进阶功能依赖系统权限或外部通道：

| 模式 / 通道 | 要求 |
|---|---|
| **基础模式（默认推荐）** | 仅需「使用情况访问」，无需 Root、无线调试或 Shizuku，即可记录屏幕使用时长、应用列表与电量统计 |
| **高级模式 · Root** | 手机已 Root（Magisk / KernelSU / SukiSU 等），并在 Root 管理器中授权本应用 |
| **高级模式 · 无线调试** | Android 11+ 的开发者选项 → 无线调试，配对一次后免 Root 使用，推荐 |
| **高级模式 · Shizuku** | 另行安装并启动 Shizuku 应用，然后在本应用中授权 |

高级模式可在「设置 → 高级采集设置」中统一选择通道、按步骤开启与停止；停止后回到基础模式并保留上次通道配置。

- 主要真机验证环境：小米 HyperOS / Android 17；Android 8.0+ 的 64 位 Android 设备做了系统 API 兼容处理（旧设备真机表现欢迎反馈）。
- 不同厂商可能限制后台运行，或改写 `dumpsys` 输出格式；逐应用耗电、系统历史等深度数据在不同品牌上的完整度可能不同。
- 纯血 HarmonyOS NEXT 与 iOS 无法安装 Android APK。
- 界面主要针对竖屏手机设计；平板、折叠屏、横屏与极端大字体下未做专门适配。

## 联网与隐私说明

- 联网仅用于检查更新和下载新版本：访问 GitHub Releases 最新版本接口与 APK 下载地址；不接入统计 SDK 或广告 SDK，不内嵌访问令牌。
- 新增 `INTERNET` 权限仅用于更新；`REQUEST_INSTALL_PACKAGES` 仅用于下载完成后调起系统安装确认页，不会静默安装。
- 数据保存在本机 `usage_guard.db`，卸载应用即清除；不会上传应用列表、使用记录、权限记录等任何信息。
- 本仓库不包含发布签名密钥、`keystore.properties`、`local.properties` 或构建产物 APK；APK 仅通过 GitHub Releases 发布。

## 从源码构建

用 Android Studio 打开 `AndroidApp` 目录，或使用 Gradle 命令行：

```powershell
cd AndroidApp
gradle :app:assembleDebug
```

环境要求：

- JDK 17
- Android SDK 36（compileSdk / targetSdk 36，minSdk 26）
- NDK 28.2.13676358（用于编译 `libusageguard_shell.so`）
- Gradle 8.11.1
- 仅打包 `arm64-v8a`

Release 构建需要自行创建签名密钥并在 `AndroidApp/keystore.properties` 中配置；仓库不提供发布密钥。

## 第三方组件

应用仅在采集探针部分（`core:adb`、`core:probe`）基于 Apache-2.0 协议的 Jiumi 开源组件，其余界面、设置分组、首页布局和功能均为独立开发；相关许可证文件保留在 `AndroidApp/core/adb/src/main/assets/licenses/` 中。Shizuku API、Conscrypt、BoringSSL、Android NDK、AndroidX、Jetpack Compose、Kotlin/kotlinx.coroutines、JSON 等依赖遵循各自的开源许可证；应用内「关于 → 第三方许可」可离线查看详情。

## 版本日志

- 最新版本说明：`releases/LATEST.md`
- 历史版本日志：`releases/v版本号/CHANGELOG.md`

## License

本项目源码采用 [PolyForm Noncommercial License 1.0.0](LICENSE) 非商业许可，`Copyright (c) 2026 xiaodong541881`：

- 允许个人学习、研究、测试、爱好项目及学校、公益组织等非商业用途；
- 允许为非商业目的修改和分发，但需保留许可证和版权声明；
- 禁止将本项目用于任何商业用途；
- 如需商业使用，须另行取得版权所有者书面授权；
- 第三方组件遵循其各自许可证。