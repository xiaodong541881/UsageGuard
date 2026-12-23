# 用量管家（UsageGuard）

一款完全离线运行的 Android 用量与隐私监控工具：查看应用使用时长、权限调用记录、应用档案与逐应用耗电，并支持在授权后开启实时监控。

> 无账号、无云服务、**不申请 INTERNET 权限**；所有数据只保存在本机数据库中。

## 下载安装

- **最新版 APK**：[GitHub Releases](https://github.com/xiaodong541881/UsageGuard/releases/latest)（v1.8.1 文件名：`UsageGuard-v1.8.1-release.apk`，也可[直接下载](https://github.com/xiaodong541881/UsageGuard/releases/download/v1.8.1/UsageGuard-v1.8.1-release.apk)）
- **系统要求**：Android 8.0（API 26）及以上、`arm64-v8a` 64 位设备
- 不需要 Google 移动服务（GMS），也不需要联网
- 安装后首次打开需要授予「使用情况访问」；通知统计、实时监控等功能按需再授权

## 主要功能

- **首页概览**：使用总时长、权限调用次数、风险应用数量、今日使用趋势与最近活动
- **应用统计**：按今天 / 本周 / 本月查看屏幕使用时长、启动次数、按小时分布和应用排行
- **电池统计**：电量与充电状态、健康信息、应用电池用量；支持「自上次充满 / 自上次拔电」两套统计口径
- **应用详情与档案**：权限明细、风险分账单、应用组件、签名证书、原生库等信息
- **记录**：权限调用与异常事件时间线，按应用 / 分类筛选，支持搜索
- **实时监控**：通过 Root、无线调试或 Shizuku 通道启动 shell 身份探针，采集权限调用事件
- **隐私与权限管理**：隐私仪表盘、应用敏感权限、系统历史、权限一键管理等
- **更新日志**：设置 → 关于 → 更新日志，或查看仓库 `releases/` 目录

## 权限与兼容性说明

基础功能使用 Android 标准接口；实时监控等进阶功能依赖系统权限或外部通道：

| 通道 | 要求 |
|---|---|
| Root | 手机已 Root（Magisk / KernelSU / SukiSU 等），并在 Root 管理器中授权本应用 |
| 无线调试 | Android 11+ 的开发者选项 → 无线调试，配对一次后免 Root 使用 |
| Shizuku | 另行安装并启动 Shizuku 应用，然后在本应用中授权 |

- 主要真机验证环境：小米 HyperOS / Android 17；理论上兼容 Android 8.0+ 的 64 位 Android 手机。
- 不同厂商可能限制后台运行，或改写 `dumpsys` 输出格式；逐应用耗电、系统历史等深度数据在不同品牌上的完整度可能不同。
- 纯血 HarmonyOS NEXT 与 iOS 无法安装 Android APK。
- 界面主要针对竖屏手机设计；平板、折叠屏、横屏与极端大字体下未做专门适配。

## 隐私说明

- 不联网、不上传数据、不包含统计 SDK 或广告 SDK。
- 数据保存在本机 `usage_guard.db`，卸载应用即清除。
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
- NDK 28.2.13676358（用于编译 `libjiumi_shell.so`）
- Gradle 8.11.1
- 仅打包 `arm64-v8a`

Release 构建需要自行创建签名密钥并在 `AndroidApp/keystore.properties` 中配置；仓库不提供发布密钥。

## 第三方组件

`AndroidApp/core/adb` 包含基于 Apache-2.0 协议的揪咪（Jiumi）采集核心移植代码，相关许可证文件保留在 `AndroidApp/core/adb/src/main/assets/licenses/` 中。Shizuku API 等依赖遵循各自的开源许可证。

## 版本日志

- 最新版本说明：`releases/LATEST.md`
- 历史版本日志：`releases/v版本号/CHANGELOG.md`

## License

本项目源码采用 [PolyForm Noncommercial License 1.0.0](LICENSE) 非商业许可：

- 允许个人学习、研究、测试、爱好项目及学校、公益组织等非商业用途；
- 允许为非商业目的修改和分发，但需保留许可证和版权声明；
- 禁止将本项目用于商业用途；
- 如需商业使用，须另行取得版权所有者书面授权；
- 第三方组件遵循其各自许可证。