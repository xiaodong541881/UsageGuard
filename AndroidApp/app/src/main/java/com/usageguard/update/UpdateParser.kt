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

/** 按数字段比较 semver（1.10.0 > 1.9.0），缺失段补 0。 */
internal fun compareVersion(a: String, b: String): Int {
    val pa = a.trim().removePrefix("v").substringBefore("-").split(".").map { it.toIntOrNull() ?: 0 }
    val pb = b.trim().removePrefix("v").substringBefore("-").split(".").map { it.toIntOrNull() ?: 0 }
    val n = maxOf(pa.size, pb.size)
    for (i in 0 until n) {
        val d = (pa.getOrNull(i) ?: 0).compareTo(pb.getOrNull(i) ?: 0)
        if (d != 0) return d
    }
    return 0
}