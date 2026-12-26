package com.usageguard.data.category

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.zip.GZIPInputStream

/** 联网分类抓取结果（区分网络失败与页面无分类）。 */
sealed interface OnlineFetch {
    data class Ok(val html: String, val finalUrl: String) : OnlineFetch
    data class Err(val reason: String, val retryable: Boolean) : OnlineFetch
}

/** 纯 Kotlin：商店页面分类解析、商店分类到内置分类映射、HTTP 重试抓取（可单测）。 */
object OnlineCategoryClassifier {
    /** 商店分类名 → UsageGuard 分类 ID。精确匹配优先，再按包含关系。 */
    private val exactMap: Map<String, Int> = mapOf(
        "通讯社交" to CategoryIds.SOCIAL, "社交" to CategoryIds.SOCIAL, "聊天" to CategoryIds.SOCIAL,
        "即时通讯" to CategoryIds.SOCIAL, "婚恋交友" to CategoryIds.SOCIAL, "社区" to CategoryIds.SOCIAL,
        "影音播放" to CategoryIds.VIDEO, "视频" to CategoryIds.VIDEO, "影视" to CategoryIds.VIDEO,
        "短视频" to CategoryIds.VIDEO, "直播" to CategoryIds.VIDEO, "电视" to CategoryIds.VIDEO,
        "音乐" to CategoryIds.MUSIC, "音频" to CategoryIds.MUSIC, "音乐音频" to CategoryIds.MUSIC,
        "电台" to CategoryIds.MUSIC, "播客" to CategoryIds.MUSIC,
        "资讯阅读" to CategoryIds.NEWS, "新闻" to CategoryIds.NEWS, "新闻资讯" to CategoryIds.NEWS,
        "阅读" to CategoryIds.READING, "图书" to CategoryIds.READING, "电子书" to CategoryIds.READING,
        "学习" to CategoryIds.READING, "教育" to CategoryIds.READING, "考试" to CategoryIds.READING,
        "办公商务" to CategoryIds.WORK, "办公" to CategoryIds.WORK, "效率" to CategoryIds.WORK,
        "商务" to CategoryIds.WORK, "邮件" to CategoryIds.WORK, "笔记" to CategoryIds.WORK,
        "金融理财" to CategoryIds.FINANCE, "金融" to CategoryIds.FINANCE, "银行" to CategoryIds.FINANCE,
        "理财" to CategoryIds.FINANCE, "支付" to CategoryIds.FINANCE, "证券" to CategoryIds.FINANCE,
        "购物" to CategoryIds.SHOPPING, "网购" to CategoryIds.SHOPPING, "电商" to CategoryIds.SHOPPING,
        "商城" to CategoryIds.SHOPPING, "团购" to CategoryIds.SHOPPING,
        "生活服务" to CategoryIds.LIFE, "生活" to CategoryIds.LIFE, "美食" to CategoryIds.LIFE,
        "外卖" to CategoryIds.LIFE, "菜谱" to CategoryIds.LIFE, "家政" to CategoryIds.LIFE,
        "出行" to CategoryIds.MAPS, "地图" to CategoryIds.MAPS, "导航" to CategoryIds.MAPS,
        "旅游" to CategoryIds.MAPS, "旅行" to CategoryIds.MAPS, "交通" to CategoryIds.MAPS,
        "打车" to CategoryIds.MAPS, "酒店" to CategoryIds.MAPS, "民宿" to CategoryIds.MAPS,
        "健康" to CategoryIds.HEALTH, "运动" to CategoryIds.HEALTH, "健康运动" to CategoryIds.HEALTH,
        "健身" to CategoryIds.HEALTH, "医疗" to CategoryIds.HEALTH, "计步" to CategoryIds.HEALTH,
        "摄影" to CategoryIds.PHOTO, "美图" to CategoryIds.PHOTO, "图片" to CategoryIds.PHOTO,
        "视频编辑" to CategoryIds.PHOTO, "剪辑" to CategoryIds.PHOTO, "相册" to CategoryIds.PHOTO,
        "摄影剪辑" to CategoryIds.PHOTO, "相机" to CategoryIds.PHOTO,
        "工具" to CategoryIds.TOOLS, "实用工具" to CategoryIds.TOOLS, "系统工具" to CategoryIds.TOOLS,
        "安全" to CategoryIds.TOOLS, "文件管理" to CategoryIds.TOOLS, "浏览器" to CategoryIds.TOOLS,
        "输入法" to CategoryIds.TOOLS, "清理" to CategoryIds.TOOLS,
        "游戏" to CategoryIds.GAME, "休闲益智" to CategoryIds.GAME, "动作射击" to CategoryIds.GAME,
        "角色扮演" to CategoryIds.GAME, "策略塔防" to CategoryIds.GAME, "模拟经营" to CategoryIds.GAME,
        "体育竞速" to CategoryIds.GAME, "棋牌" to CategoryIds.GAME, "网络游戏" to CategoryIds.GAME,
        "单机游戏" to CategoryIds.GAME, "卡牌" to CategoryIds.GAME, "冒险" to CategoryIds.GAME,
        "系统" to CategoryIds.SYSTEM,
    )

    /** 未分类时允许的兜底关键词（只作为低置信建议）。 */
    private val looseMap: List<Pair<String, Int>> = listOf(
        "社交" to CategoryIds.SOCIAL, "聊天" to CategoryIds.SOCIAL,
        "视频" to CategoryIds.VIDEO, "影视" to CategoryIds.VIDEO, "直播" to CategoryIds.VIDEO,
        "音乐" to CategoryIds.MUSIC, "音频" to CategoryIds.MUSIC,
        "新闻" to CategoryIds.NEWS, "资讯" to CategoryIds.NEWS,
        "阅读" to CategoryIds.READING, "学习" to CategoryIds.READING, "图书" to CategoryIds.READING,
        "办公" to CategoryIds.WORK, "效率" to CategoryIds.WORK,
        "金融" to CategoryIds.FINANCE, "银行" to CategoryIds.FINANCE, "理财" to CategoryIds.FINANCE,
        "购物" to CategoryIds.SHOPPING, "电商" to CategoryIds.SHOPPING,
        "生活" to CategoryIds.LIFE, "外卖" to CategoryIds.LIFE, "美食" to CategoryIds.LIFE,
        "地图" to CategoryIds.MAPS, "导航" to CategoryIds.MAPS, "出行" to CategoryIds.MAPS, "旅行" to CategoryIds.MAPS,
        "健康" to CategoryIds.HEALTH, "运动" to CategoryIds.HEALTH,
        "摄影" to CategoryIds.PHOTO, "剪辑" to CategoryIds.PHOTO, "相机" to CategoryIds.PHOTO,
        "工具" to CategoryIds.TOOLS,
        "游戏" to CategoryIds.GAME,
    )

    fun mapStoreCategory(raw: String): Int? {
        val s = raw.trim().trim('"', '\'', ' ', '|', '/', '-', '·')
            .replace("&amp;".toRegex(), "&")
            .replace(Regex("\\s+"), "")
        if (s.isEmpty() || s.length > 20) return null
        exactMap[s]?.let { return it }
        // 常见组合："休闲益智 / 策略" 拆开逐个精确匹配，避免宽松子串误判
        val parts = raw.split('/', '|', ',', '·', ' ', '>', '&').map { it.trim() }.filter { it.isNotEmpty() }
        for (p in parts) exactMap[p]?.let { return it }
        return null
    }

    private fun looseMatch(text: String): Int? {
        val t = text.lowercase(Locale.ROOT)
        return looseMap.firstOrNull { t.contains(it.first) }?.second
    }

    private val metaRe = Regex(
        """<meta[^>]+(?:name|property|itemprop)\s*=\s*["'](?:applicationCategory|category|og:category|keywords)["'][^>]*>""",
        RegexOption.IGNORE_CASE,
    )
    private val contentRe = Regex("""content\s*=\s*["']([^"']{1,120})["']""", RegexOption.IGNORE_CASE)
    private val jsonLdCatRe = Regex(
        """"applicationCategory"\s*:\s*"([^"]{1,100})"""", RegexOption.IGNORE_CASE,
    )
    private val jsonLdNameRe = Regex(""""name"\s*:\s*"([^"]{1,160})"""", RegexOption.IGNORE_CASE)
    private val titleRe = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val labelRegionRe = Regex(
        """<(?:a|span|div|li)[^>]*(?:class|id|data-[a-z-]+)\s*=\s*["'][^"']*(?:category|cat-|crumb|tag|classify|app-info)[^"']*["'][^>]*>(.*?)</(?:a|span|div|li)>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val tagRe = Regex("<[^>]+>")

    private fun stripTags(s: String): String = tagRe.replace(s, " ").replace("&nbsp;", " ").replace("&amp;", "&")
        .replace(Regex("\\s+"), " ").trim()

    /** 解析结果：confidence=high 表示来自明确分类字段或分类标签；low 为页面文本弱线索。 */
    data class Parsed(val categoryId: Int?, val confidence: String, val rawCategory: String?, val appName: String?)

    /**
     * 结构化优先解析：JSON-LD applicationCategory、meta 分类字段、分类标签节点；
     * 只在明确字段命中时给高置信；正文全文 contains 不再参与高置信判断，避免推荐/页脚词干扰。
     */
    fun parsePage(html: String, expectedPkg: String? = null, expectedLabel: String? = null): Parsed {
        val title = titleRe.find(html)?.groupValues?.getOrNull(1)?.let { stripTags(it) }
        var appName: String? = null
        val jsonLdName = jsonLdNameRe.find(html)?.groupValues?.getOrNull(1)
        if (!jsonLdName.isNullOrBlank()) appName = jsonLdName
        if (expectedPkg != null) {
            // 页面必须提到该包名或应用名，否则可能是商店 404/推荐页
            val hasPkg = html.contains(expectedPkg, ignoreCase = true)
            val hasLabel = !expectedLabel.isNullOrBlank() && html.contains(expectedLabel, ignoreCase = true)
            val hasName = jsonLdName != null && !expectedLabel.isNullOrBlank() &&
                jsonLdName.contains(expectedLabel, ignoreCase = true)
            if (!hasPkg && !hasLabel && !hasName) {
                return Parsed(null, "low", null, appName)
            }
        }
        // 1) JSON-LD applicationCategory
        jsonLdCatRe.find(html)?.groupValues?.getOrNull(1)?.let { raw ->
            mapStoreCategory(raw)?.let { return Parsed(it, "high", raw, appName) }
        }
        // 2) meta 明确分类字段
        for (m in metaRe.findAll(html)) {
            val tag = m.value
            val key = Regex("""(?:name|property|itemprop)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(tag)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT) ?: continue
            if (key == "keywords") continue // keywords 噪音大，仅低置信
            val content = contentRe.find(tag)?.groupValues?.getOrNull(1) ?: continue
            mapStoreCategory(content)?.let { return Parsed(it, "high", content, appName) }
        }
        // 3) 分类标签区域节点（只取短文本，避免整个段落）
        for (m in labelRegionRe.findAll(html)) {
            val text = stripTags(m.groupValues.getOrNull(1).orEmpty())
            if (text.isEmpty() || text.length > 40) continue
            mapStoreCategory(text)?.let { return Parsed(it, "high", text, appName) }
            // 节点形如 "分类：工具 / 效率"
            val afterColon = text.substringAfter('：', "").substringAfter(':', "").trim()
            if (afterColon.isNotEmpty()) mapStoreCategory(afterColon)?.let { return Parsed(it, "high", afterColon, appName) }
        }
        // 4) 低置信：页面标题/关键词里的分类词
        val lowSource = buildString {
            title?.let { append(it).append(' ') }
            Regex("""<meta[^>]+name\s*=\s*["']keywords["'][^>]*>""", RegexOption.IGNORE_CASE).find(html)?.value?.let {
                contentRe.find(it)?.groupValues?.getOrNull(1)?.let { kw -> append(kw) }
            }
        }
        val loose = looseMatch(lowSource)
        return Parsed(loose, "low", null, appName)
    }

    /** 将多个商店结果按置信度/一致性合并：两源一致>单源高置信>低置信建议。 */
    fun combine(results: List<Pair<String, Parsed>>): Pair<Int?, String> {
        val highs = results.filter { it.second.confidence == "high" && it.second.categoryId != null }
        if (highs.size >= 2 && highs.map { it.second.categoryId }.distinct().size == 1) {
            return highs.first().second.categoryId to "HIGH（${highs.joinToString("+") { it.first }}一致）"
        }
        if (highs.isNotEmpty()) {
            return highs.first().second.categoryId to "HIGH（${highs.first().first}）"
        }
        val lows = results.filter { it.second.confidence == "low" && it.second.categoryId != null }
        if (lows.size >= 2 && lows.map { it.second.categoryId }.distinct().size == 1) {
            return lows.first().second.categoryId to "LOW（${lows.joinToString("+") { it.first }}一致）"
        }
        return null to ""
    }

    /**
     * 带重试的单源抓取：仅超时/IO/429/5xx 重试，最多额外 2 次（共 3 次），退避由调用方 sleep。
     * 返回 Err 时 reason 已区分为无网络/超时/限流反爬/服务器错误/页面不存在。
     */
    fun fetch(
        url: String,
        connectTimeoutMs: Int = 7000,
        readTimeoutMs: Int = 9000,
        maxRedirects: Int = 3,
        maxBytes: Int = 600_000,
        maxAttempts: Int = 3,
        sleepMs: (Long) -> Unit = { Thread.sleep(it) },
    ): OnlineFetch {
        var lastErr: OnlineFetch.Err? = null
        for (attempt in 1..maxAttempts.coerceAtLeast(1)) {
            val r = fetchOnce(url, connectTimeoutMs, readTimeoutMs, maxRedirects, maxBytes)
            if (r is OnlineFetch.Ok) return r
            lastErr = r as OnlineFetch.Err
            if (!lastErr.retryable || attempt >= maxAttempts) break
            sleepMs((500L * attempt).coerceAtMost(1500L))
        }
        return lastErr ?: OnlineFetch.Err("未知错误", false)
    }

    private fun fetchOnce(
        url: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        maxRedirects: Int,
        maxBytes: Int,
    ): OnlineFetch {
        var current = url
        var redirects = 0
        while (true) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(current).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36")
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
                    setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.7")
                    setRequestProperty("Accept-Encoding", "gzip")
                    setRequestProperty("Referer", "https://www.coolapk.com/")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                    if (loc.isNullOrBlank() || redirects >= maxRedirects) {
                        return OnlineFetch.Err("页面重定向异常", false)
                    }
                    current = URL(URL(current), loc).toString()
                    redirects++
                    continue
                }
                if (code == 404 || code == 410) return OnlineFetch.Err("商店未收录该应用（404）", false)
                if (code == 429) return OnlineFetch.Err("访问被限流（429）", true)
                if (code in 500..599) return OnlineFetch.Err("商店服务器错误（$code）", true)
                if (code !in 200..299) return OnlineFetch.Err("商店返回异常（$code）", false)
                val enc = conn.contentEncoding?.lowercase(Locale.ROOT)
                val stream = if (enc == "gzip") GZIPInputStream(conn.inputStream) else conn.inputStream
                stream.use { ins ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (total < maxBytes) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        val take = minOf(n, maxBytes - total)
                        out.write(buf, 0, take)
                        total += take
                    }
                    val text = String(out.toByteArray(), Charsets.UTF_8)
                    if (text.isBlank()) return OnlineFetch.Err("商店返回空页面", false)
                    return OnlineFetch.Ok(text, current)
                }
            } catch (t: java.net.SocketTimeoutException) {
                return OnlineFetch.Err("请求超时", true)
            } catch (t: java.net.UnknownHostException) {
                return OnlineFetch.Err("无网络连接", true)
            } catch (t: java.net.ConnectException) {
                return OnlineFetch.Err("无法连接商店服务器", true)
            } catch (t: java.io.IOException) {
                val msg = t.message.orEmpty()
                val timeout = msg.contains("timeout", true) || msg.contains("timed out", true)
                return OnlineFetch.Err(if (timeout) "请求超时" else "网络读写失败", true)
            } catch (t: Throwable) {
                return OnlineFetch.Err("请求失败：${t.javaClass.simpleName}", false)
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
    }
}