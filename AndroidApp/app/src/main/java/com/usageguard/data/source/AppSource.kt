package com.usageguard.data.source

/**
 * 应用安装来源六桶分类（方案 v2.1 阶段一）。
 *
 * 分类只依据安装路径 / 标志位 / 安装者等可采集事实，**不对具体包名做特判**；
 * 桶与桶互斥，任意输入必落入且仅落入一个桶（分类器为全函数）。
 */
enum class AppSource(val label: String) {
    /** 系统模块：APEX 模块（codePath 位于 /apex/ 下）。 */
    SYSTEM_MODULE("系统模块"),

    /** 系统组件：overlay 包（overlayTarget 非空）；或共享系统 UID（sharedUserId 非空且 uid<10000）；
     *  或系统分区包但无启动入口（无 MAIN/LAUNCHER 组件）。 */
    SYSTEM_COMPONENT("系统组件"),

    /** 系统预装：系统分区或 FLAG_SYSTEM/FLAG_UPDATED_SYSTEM_APP，且不属于系统模块/系统组件。 */
    SYSTEM_PREINSTALLED("系统预装"),

    /** 应用商店：非系统包，installer 命中商店白名单（小米应用商店/Google Play/应用宝/华为/OPPO/vivo/步步高）。 */
    APP_STORE("应用商店"),

    /** 自行安装：非系统包，codePath 位于 /data/app/ 下，来源非商店
     *  （含包安装器、adb、未知或空来源）。 */
    SIDELOADED("自行安装"),

    /** 其他：无法按上述规则判定的情况（解析失败、非系统分区且非 /data/app 等）。 */
    OTHER("其他"),
}

/** 分类器输入：与采集通道无关的最小判定字段；缺字段不编造（null/false 原样参与判定）。 */
data class AppSourceInput(
    val sourceDir: String? = null,
    /** FLAG_SYSTEM 或 FLAG_UPDATED_SYSTEM_APP 任一为真。 */
    val systemFlags: Boolean = false,
    /** dumpsys package 中 overlayTarget 字段；非空表示 overlay 包。 */
    val overlayTarget: String? = null,
    /** 来自 cmd overlay list 的 overlay 包集合命中（overlayTarget 缺失时的补充信号）。 */
    val isOverlay: Boolean = false,
    /** 共享 UID 名（dumpsys sharedUser=...）；非共享包为 null。 */
    val sharedUserId: String? = null,
    /** 安装 uid；未知为 -1。 */
    val uid: Int = -1,
    /** 是否有 MAIN/LAUNCHER 启动入口。 */
    val hasLauncher: Boolean = false,
    /** 安装者包名（pm list packages -i）；未知/空为 null。 */
    val installer: String? = null,
) {
    val inSystemPartition: Boolean get() = AppSourceClassifier.inSystemPartition(sourceDir)
}

/** 六桶分类器（纯函数，无 Android 依赖，可单测）。 */
object AppSourceClassifier {

    /** 系统分区前缀（codePath 前缀匹配，优先级高于 /data/app 判定）。 */
    val SYSTEM_PARTITIONS = listOf(
        "/system/", "/system_ext/", "/product/", "/vendor/", "/odm/", "/oem/", "/cust/",
    )

    /** 主流应用商店白名单（分类只认 installer 是否在此集合，不做包名特判）。 */
    val STORE_INSTALLERS = setOf(
        "com.xiaomi.market",          // 小米应用商店
        "com.android.vending",        // Google Play
        "com.tencent.android.qqdownloader", // 应用宝
        "com.huawei.appmarket",       // 华为应用市场
        "com.oppo.market",            // OPPO 软件商店
        "com.vivo.appstore",          // vivo 应用商店
        "com.bbk.appstore",           // 步步高
    )

    /** 常见的包安装器（不作为商店判定；仅文档化，供显示归一化参考）。 */
    val PACKAGE_INSTALLERS = setOf(
        "com.android.packageinstaller",
        "com.miui.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.shell",
        "adb",
    )

    fun inSystemPartition(sourceDir: String?): Boolean =
        sourceDir?.let { d -> SYSTEM_PARTITIONS.any { d.startsWith(it) } } ?: false

    /**
     * 判定顺序（互斥，全函数）：
     *  1. codePath 以 /apex/ 开头 → 系统模块
     *  2. overlay（overlayTarget 非空或 isOverlay）→ 系统组件
     *  3. 系统（FLAG_SYSTEM/UPDATED_SYSTEM_APP 或系统分区）：
     *       共享系统 UID（sharedUserId 非空且 0<=uid<10000）或 无启动入口 → 系统组件；否则 → 系统预装
     *  4. 非系统且 installer 命中商店白名单 → 应用商店
     *  5. 非系统且 codePath 以 /data/app/ 开头 → 自行安装（来源非商店，含包安装器/adb/未知/空）
     *  6. 其余 → 其他
     */
    fun classify(input: AppSourceInput): AppSource = when {
        input.sourceDir?.startsWith("/apex/") == true -> AppSource.SYSTEM_MODULE
        input.overlayTarget != null || input.isOverlay -> AppSource.SYSTEM_COMPONENT
        input.systemFlags || input.inSystemPartition -> when {
            input.sharedUserId != null && input.uid in 0 until 10000 -> AppSource.SYSTEM_COMPONENT
            !input.hasLauncher -> AppSource.SYSTEM_COMPONENT
            else -> AppSource.SYSTEM_PREINSTALLED
        }
        input.installer?.lowercase() in STORE_INSTALLERS -> AppSource.APP_STORE
        input.sourceDir?.startsWith("/data/app/") == true -> AppSource.SIDELOADED
        else -> AppSource.OTHER
    }
}
