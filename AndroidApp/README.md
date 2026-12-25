# 用量管家（UsageGuard）— 安装与使用说明

> 本地优先单机 Android 应用：无账号、无云服务，监控数据仅保存在本机数据库 `usage_guard.db`。
> 联网仅用于检查更新和下载新版本（GitHub Releases）；不会上传您的个人隐私，也不会上传手机中任何应用的信息（包括应用列表、使用记录、权限记录等）。
> 当前版本：v2.2.0（versionCode 25）。最低支持 Android 8.0（API 26），release 包仅 `arm64-v8a`。

## 主要功能

- **首页概览**：使用总时长、权限调用次数、风险应用数量、最近活动、今日趋势与状态条
- **应用统计**：今天 / 本周 / 本月屏幕使用与后台次数、按小时分布、应用排行、分类与统计详情
- **电池统计**：电量与充电状态、健康信息、每日耗电、应用电池用量；支持「自上次充满 / 自上次拔电」双口径
- **应用管理**：应用列表（来源分组/状态筛选/搜索/排序）、统一应用详情、应用档案页、强行停止/停用/启用/卸载、APK 备份与恢复
- **记录与监控**：权限调用、网络与异常事件的时间线/应用/分类/流量视图、24 类权限分类与分类详情搜索、事件详情权限用途说明；Root / 无线调试 / Shizuku 三通道实时探针
- **隐私与权限**：隐私仪表盘、应用敏感权限、系统历史、权限一键管理、风险分与异常提醒、监控白名单
- **检查更新**：设置 → 关于 → 检查更新；自动检查更新默认开启，每天首次回到前台检查一次，可在关于页关闭
- **许可与关于**：关于页提供功能介绍、更新日志、项目地址、许可协议（PolyForm Noncommercial 1.0.0）、第三方许可与开发者信息

## 联网与隐私说明

- 仅申请并使用网络访问 GitHub Releases 最新版本接口与下载新版本 APK；不接入统计 SDK、广告 SDK，不内嵌访问令牌。
- 除检查/下载更新外，全部功能离线可用，数据只写入本机数据库与本地偏好设置。
- 新增 `REQUEST_INSTALL_PACKAGES` 仅用于下载完成后调起系统安装确认页，不会静默安装。
- 首次引导、关于页、设置页统一联网隐私文案：「联网仅用于软件更新，不上传个人隐私及任何应用信息」。

## 基础模式与高级模式

| 模式 | 需要什么 | 说明 |
|---|---|---|
| **基础模式（默认推荐）** | 仅「使用情况访问」 | 无需 Root、无线调试或 Shizuku，即可记录屏幕使用时长、应用列表与电量统计 |
| **高级模式** | Root / 无线调试 / Shizuku 任选其一 | 在「设置 → 高级采集设置」中按步骤开启，可记录权限调用、网络活动等高级数据 |

## 高级采集通道

| 通道 | 需要什么 | 说明 |
|---|---|---|
| **Root** | 手机已 Root（Magisk / KernelSU / SukiSU 等） | 应用内开始监控，首次在 Root 管理器中授权 |
| **无线调试** | Android 11+ 开发者选项 → 无线调试 | 配对一次后免 Root 使用，推荐 |
| **Shizuku** | 安装并启动 Shizuku 应用 | 在本应用内授权后使用 |

## 构建

```powershell
$env:JAVA_HOME='<JDK 17 路径>'
$env:ANDROID_HOME='<Android SDK 36 路径>'
gradle :app:assembleDebug --offline
gradle :app:assembleRelease --offline
```

- 工程根目录：`AndroidApp`（需 `local.properties` 指向本机 Android SDK）
- 签名：根目录 `keystore.properties` + `release.keystore`（不提交到公开仓库）
- 单测：`gradle :app:testDebugUnitTest --offline`

## License

源码采用 [PolyForm Noncommercial License 1.0.0](../LICENSE) 非商业许可，`Copyright (c) 2026 xiaodong541881`：

- 允许非商业个人学习、研究、测试、爱好项目及学校/公益组织等非商业用途；
- 允许为非商业目的修改和分发，但需保留许可证与版权声明；
- 禁止任何商业使用。

第三方组件（Shizuku、Conscrypt、BoringSSL、Android NDK、AndroidX、Jetpack Compose、Kotlin/kotlinx.coroutines、JSON）的许可文本见 `core/adb/src/main/assets/licenses/` 与 `app/src/main/assets/licenses/`；应用内「关于 → 第三方许可」可离线查看。