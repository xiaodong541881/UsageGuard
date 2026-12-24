package com.usageguard.update

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** GitHub 最新 Release 中更新所需的字段；版本号来自 tag_name，不写死。 */
data class LatestRelease(
    val version: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val summary: List<String>,
)

/** 解析 GitHub API `releases/latest` 响应；优先读取正式资产，缺失 APK 时抛出可读错误。 */
internal fun parseLatestRelease(json: String): LatestRelease {
    val root = JSONObject(json)
    val version = normalizeVersion(root.optString("tag_name"))
    if (version.isBlank()) throw IOException("最新版本号缺失")
    val assets = root.optJSONArray("assets") ?: JSONArray()
    var chosen: JSONObject? = null
    var fallback: JSONObject? = null
    for (i in 0 until assets.length()) {
        val asset = assets.optJSONObject(i) ?: continue
        val name = asset.optString("name")
        if (!name.endsWith(".apk", ignoreCase = true)) continue
        if (fallback == null) fallback = asset
        if (name.equals("UsageGuard-v$version-release.apk", ignoreCase = true)) {
            chosen = asset
            break
        }
    }
    val asset = chosen ?: fallback ?: throw IOException("发布中未找到 APK 安装包")
    val url = asset.optString("browser_download_url")
    if (url.isBlank()) throw IOException("APK 下载地址缺失")
    return LatestRelease(
        version = version,
        apkUrl = url,
        sizeBytes = asset.optLong("size", -1L),
        summary = parseReleaseSummary(root.optString("body")),
    )
}

/** 只取 `## 更新摘要` 下的 3～6 条短句；无摘要段时回退到正文前几条 bullet。 */
internal fun parseReleaseSummary(body: String): List<String> {
    if (body.isBlank()) return emptyList()
    val lines = body.lines()
    val inSection = mutableListOf<String>()
    var inside = false
    for (raw in lines) {
        val line = raw.trim()
        if (line.startsWith("## ")) {
            val heading = line.removePrefix("## ").replace("*", "").trim()
            if (heading.contains("更新摘要")) {
                inside = true
                continue
            } else if (inside) {
                break
            }
        }
        if (inside) {
            cleanBullet(line)?.let { inSection.add(it) }
        }
    }
    val picked = if (inSection.isNotEmpty()) inSection else {
        lines.asSequence().map { cleanBullet(it.trim()) }.filterNotNull().toList()
    }
    return picked.map { cleanInlineMarkdown(it) }
        .filter { it.isNotBlank() }
        .distinct()
        .take(6)
}

private fun cleanBullet(line: String): String? = when {
    line.startsWith("- ") -> line.removePrefix("- ").trim()
    line.startsWith("* ") -> line.removePrefix("* ").trim()
    line.startsWith("• ") -> line.removePrefix("• ").trim()
    else -> null
}

private fun cleanInlineMarkdown(text: String): String =
    text.replace("**", "")
        .replace("__", "")
        .replace("`", "")
        .trim()

/** 去掉 tag 前缀 v 与预发布后缀；非法/空值返回空串。 */
internal fun normalizeVersion(raw: String): String =
    raw.trim().removePrefix("v").removePrefix("V")
        .substringBefore("-")
        .takeIf { it.matches(Regex("^\\d+(\\.\\d+){1,3}$")) }
        ?: ""

/** 是否 latest 比 current 新。 */
internal fun isNewerVersion(latest: String, current: String): Boolean =
    compareVersion(latest, current) > 0

/** 按 SemVer 2.0.0 比较版本：先比主版本号，再按预发布标识符规则比较；构建元数据不参与优先级。 */
internal fun compareVersion(a: String, b: String): Int {
    val (coreA, preA) = splitVersion(a)
    val (coreB, preB) = splitVersion(b)
    val coreCount = maxOf(coreA.size, coreB.size)
    for (i in 0 until coreCount) {
        val diff = (coreA.getOrNull(i) ?: java.math.BigInteger.ZERO)
            .compareTo(coreB.getOrNull(i) ?: java.math.BigInteger.ZERO)
        if (diff != 0) return diff
    }
    if (preA == null && preB == null) return 0
    if (preA == null) return 1 // 正式版高于同主版本的预发布版
    if (preB == null) return -1
    val count = maxOf(preA.size, preB.size)
    for (i in 0 until count) {
        val left = preA.getOrNull(i) ?: return -1 // 前缀相同时，字段更多者更高
        val right = preB.getOrNull(i) ?: return 1
        val leftNumber = left.toBigIntegerOrNull()
        val rightNumber = right.toBigIntegerOrNull()
        val diff = when {
            leftNumber != null && rightNumber != null -> leftNumber.compareTo(rightNumber)
            leftNumber != null -> -1 // 纯数字标识符低于非数字标识符
            rightNumber != null -> 1
            else -> left.compareTo(right) // 仅含字母和连接号的标识符按 ASCII 字典序比较
        }
        if (diff != 0) return diff
    }
    return 0
}

private fun splitVersion(raw: String): Pair<List<java.math.BigInteger>, List<String>?> {
    val text = raw.trim().removePrefix("v").removePrefix("V").substringBefore("+")
    val dash = text.indexOf('-')
    val coreText = if (dash >= 0) text.substring(0, dash) else text
    val preText = if (dash >= 0) text.substring(dash + 1) else null
    val core = coreText.split('.').map { it.toBigIntegerOrNull() ?: java.math.BigInteger.ZERO }
    return core to preText?.split('.')
}