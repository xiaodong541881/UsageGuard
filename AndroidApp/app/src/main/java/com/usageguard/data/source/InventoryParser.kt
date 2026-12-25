package com.usageguard.data.source

/**
 * 系统包清单文本解析器（纯 JVM 可测）。
 *
 * 输入为三通道 shell 命令的输出：
 *  - `pm list packages -U -i --user 0`            → 已安装（含已停用）包集合 + uid + installer
 *  - `dumpsys package packages`                   → 每包 codePath / pkgFlags / sharedUser / overlayTarget / 用户状态
 *  - `cmd package query-activities --components ... LAUNCHER` → 有启动入口的包集合
 *  - `cmd overlay list --user 0`                  → overlay 包集合（补充信号，部分机型 dumpsys 不含 overlayTarget）
 *
 * 解析规则对齐 core:probe PackageDump.parse（已在真机验证过的格式），
 * 仅取分类所需字段；解析失败/格式缺失的字段按 null/false 处理，不编造。
 */
object InventoryParser {

    /** `package:com.foo installer=com.xiaomi.market uid=10123` / `uid:10196`（installer=null 视为无；uid 分隔符兼容 = 与 :）。 */
    private val PM_LIST = Regex("""^package:([\w.\-]+)(?:\s+installer=(\S+))?(?:\s+uid[:=](\d+))?$""")
    /** 真机输出两种形态都兼容：`com.foo/.MainActivity`（Android 14+ 实测）与 `package:com.foo/.MainActivity`。 */
    private val LAUNCHER = Regex("""^(?:package:\s*)?([\w.\-]+)/""")
    /** 新版：`[overlay] com.foo (target=...)`；旧版：`com.foo (target=...)`。 */
    private val OVERLAY = Regex("""^\s*(?:\[overlay\]\s+)?([\w.\-]+)\s+\(target=(\S+)""")
    /** `  Package [com.foo] (hash):` */
    private val PACKAGE_HEADER = Regex("""^  Package \[([\w.\-]+)\]""")
    /** `User 0: installed=true hidden=false suspended=false stopped=false ...` */
    private val USER_LINE = Regex("""User (\d+): .*\binstalled=(true|false)\b.*""")
    private val ENABLED = Regex("""\benabled=(\d+)\b""")
    private val SUSPENDED = Regex("""\bsuspended=(true|false)\b""")

    /** `pm list packages -U -i` → (uid, installer)。installer 为 "null" 或缺失视为 null。 */
    fun parsePmList(output: String): Map<String, Pair<Int?, String?>> {
        val out = LinkedHashMap<String, Pair<Int?, String?>>()
        for (line in output.lineSequence()) {
            val m = PM_LIST.find(line) ?: continue
            val pkg = m.groupValues[1]
            val installer = m.groupValues[2].takeIf { it.isNotBlank() && it != "null" }
            val uid = m.groupValues[3].toIntOrNull()
            out[pkg] = uid to installer
        }
        return out
    }

    /** `cmd package query-activities --components` → 有启动入口的包集合。 */
    fun parseLauncherList(output: String): Set<String> {
        val out = LinkedHashSet<String>()
        for (line in output.lineSequence()) {
            LAUNCHER.find(line)?.let { out.add(it.groupValues[1]) }
        }
        return out
    }

    /** `cmd overlay list` → overlay 包集合（同时接受旧版无 [overlay] 前缀的格式）。 */
    fun parseOverlayList(output: String): Set<String> {
        val out = LinkedHashSet<String>()
        for (line in output.lineSequence()) {
            OVERLAY.find(line)?.let { out.add(it.groupValues[1]) }
        }
        return out
    }

    /** 单包元数据（来自 dumpsys package packages 的 Package [x] 块）。 */
    data class PkgMeta(
        val codePath: String? = null,
        val flags: Set<String> = emptySet(),
        val sharedUser: String? = null,
        val overlayTarget: String? = null,
        val enabled: Boolean? = null,
        val suspended: Boolean? = null,
        val installed: Boolean? = null,
        val installer: String? = null,
        val initiating: String? = null,
        val originating: String? = null,
    ) {
        /** 优先取发起/来源安装者，其次安装者；空值/null 原样忽略。 */
        val effectiveInstaller: String?
            get() = listOf(originating, initiating, installer)
                .firstOrNull { !it.isNullOrBlank() && it != "null" }

        val system: Boolean
            get() = "SYSTEM" in flags || "UPDATED_SYSTEM_APP" in flags ||
                AppSourceClassifier.inSystemPartition(codePath)
        val updatedSystemApp: Boolean get() = "UPDATED_SYSTEM_APP" in flags
    }

    /** `dumpsys package packages` → 每包元数据（仅用户 0 状态；多用户设备取 User 0 行）。 */
    fun parsePackageDump(dump: String): Map<String, PkgMeta> {
        val out = LinkedHashMap<String, PkgMeta>()
        var pkg: String? = null
        var meta = PkgMeta()
        var inPackage = false
        for (line in dump.lineSequence()) {
            val t = line.trim()
            if (t.isEmpty()) continue
            if (!line.first().isWhitespace()) {
                // 顶层小节（Packages: / Shared users: / ...）结束当前包块
                if (inPackage && pkg != null) out[pkg] = meta
                pkg = null; meta = PkgMeta(); inPackage = false
                continue
            }
            val header = PACKAGE_HEADER.find(line)
            if (header != null) {
                if (inPackage && pkg != null) out[pkg] = meta
                pkg = header.groupValues[1]
                meta = PkgMeta()
                inPackage = true
                continue
            }
            val name = pkg ?: continue
            val userMatch = USER_LINE.find(t)
            when {
                t.startsWith("pkgFlags=[") && t.endsWith(']') ->
                    meta = meta.copy(
                        flags = t.substringAfter('[').substringBeforeLast(']')
                            .split(' ').filter(String::isNotBlank).toSet()
                    )
                t.startsWith("sharedUser=SharedUserSetting{") ->
                    meta = meta.copy(
                        sharedUser = t.substringAfter(' ', "").substringBefore('/').takeIf(String::isNotBlank)
                    )
                t.startsWith("codePath=") ->
                    meta = meta.copy(codePath = t.substringAfter('=').takeIf(String::isNotBlank))
                t.startsWith("overlayTarget=") ->
                    meta = meta.copy(overlayTarget = t.substringAfter('=').takeIf(String::isNotBlank))
                t.contains("installerPackageName=") ->
                    meta = meta.copy(installer = installerValueOf(t, "installerPackageName"))
                t.contains("initiatingPackageName=") ->
                    meta = meta.copy(initiating = installerValueOf(t, "initiatingPackageName"))
                t.contains("originatingPackageName=") ->
                    meta = meta.copy(originating = installerValueOf(t, "originatingPackageName"))
                userMatch != null && userMatch.groupValues[1] == "0" ->
                    meta = meta.copy(
                        enabled = ENABLED.find(t)?.groupValues?.get(1)?.toIntOrNull()?.let { it == 0 },
                        suspended = SUSPENDED.find(t)?.groupValues?.get(1)?.toBooleanStrictOrNull(),
                        installed = userMatch.groupValues[2] == "true",
                    )
            }
        }
        if (inPackage && pkg != null) out[pkg] = meta
        return out
    }

    private fun installerValueOf(line: String, key: String): String? =
        Regex("""\b$key=(\S+)""").find(line)?.groupValues?.get(1)
            ?.takeIf { it.isNotBlank() && it != "null" }

    /**
     * 合并四路输出为包快照列表。
     * 包集合以 `pm list packages -U -i` 为准（已安装含已停用）；dumpsys 提供元数据；
     * launcher/overlay 提供入口与 overlay 信号。dumpsys 中缺包的字段按缺省值处理。
     */
    fun inventory(
        pmList: String,
        packageDump: String,
        launcherList: String?,
        overlayList: String?,
        uninstalledList: String? = null,
    ): List<AppSnapshot> {
        val entries = parsePmList(pmList)
        val metas = parsePackageDump(packageDump)
        val launchers = parseLauncherList(launcherList.orEmpty())
        val overlays = parseOverlayList(overlayList.orEmpty())
        val installed = entries.map { (pkg, entry) ->
            val meta = metas[pkg] ?: PkgMeta()
            AppSnapshot(
                pkg = pkg,
                uid = entry.first ?: -1,
                sourceDir = meta.codePath,
                system = meta.system,
                updatedSystemApp = meta.updatedSystemApp,
                overlayTarget = meta.overlayTarget,
                isOverlay = meta.overlayTarget != null || pkg in overlays,
                sharedUserId = meta.sharedUser,
                installer = entry.second ?: meta.effectiveInstaller,
                hasLauncher = pkg in launchers,
                enabled = meta.enabled ?: true,
                suspended = meta.suspended ?: false,
                installed = meta.installed ?: true,
            )
        }
        // -u 清单中已不在已安装集合里的包：保留数据/多用户的已卸载包（如私密空间、软件包安装程序）
        val retained = parsePmList(uninstalledList.orEmpty())
            .filterKeys { it !in entries }
            .map { (pkg, entry) ->
                val meta = metas[pkg] ?: PkgMeta()
                AppSnapshot(
                    pkg = pkg,
                    uid = entry.first ?: -1,
                    sourceDir = meta.codePath,
                    system = meta.system,
                    updatedSystemApp = meta.updatedSystemApp,
                    overlayTarget = meta.overlayTarget,
                    isOverlay = meta.overlayTarget != null || pkg in overlays,
                    sharedUserId = meta.sharedUser,
                    installer = entry.second ?: meta.effectiveInstaller,
                    hasLauncher = pkg in launchers,
                    enabled = meta.enabled ?: true,
                    suspended = meta.suspended ?: false,
                    installed = false,
                )
            }
        return installed + retained
    }
}
