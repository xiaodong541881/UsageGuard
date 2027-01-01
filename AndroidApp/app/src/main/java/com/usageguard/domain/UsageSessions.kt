package com.usageguard.domain

/** 前台使用事件类型（与 Android UsageEvents 解耦，纯逻辑可单测）。 */
enum class UsageEventType { RESUMED, PAUSED, SCREEN_OFF }

/** 一条前台活动事件（className 用于区分同应用内不同 Activity，避免旧 Activity 的 PAUSED 误结束新会话）。 */
data class UsageEvent(val ts: Long, val pkg: String, val type: UsageEventType, val className: String? = null)

/** 一段屏幕顶层应用的前台会话。 */
data class ForegroundSession(val pkg: String, val startMs: Long, val endMs: Long)

/**
 * 从原始 UsageEvents 事件流还原「屏幕顶层应用」的前台会话（全 App 屏幕使用时长统一算法）。
 *
 * 规则：
 * 1. 只把最近一次 RESUMED 的包当作当前顶层；新的 RESUMED 会先结束上一段（处理切应用、应用内 Activity 切换、弹层/闪屏）。
 * 2. PAUSED 只结束当前顶层包自己的会话；旧 Activity / 后台包迟到的 PAUSED 直接忽略，不能把当前前台会话清空。
 * 3. 同一时间戳的零长会话忽略；末尾仍未闭合的会话截断到 endMs（锁屏、进程被杀、尾事件缺失）。
 * 4. 事件按时间稳定排序，不要求调用方预先保证顺序。
 */
fun foregroundSessions(events: List<UsageEvent>, endMs: Long): List<ForegroundSession> {
    if (events.isEmpty() || endMs <= 0L) return emptyList()
    val sorted = if (events.size > 1) events.sortedBy { it.ts } else events
    val out = ArrayList<ForegroundSession>()
    var topPkg: String? = null
    var topStart = 0L
    val topClasses = HashSet<String>()

    fun close(endTs: Long) {
        val pkg = topPkg ?: return
        val end = minOf(endTs, endMs)
        if (end > topStart) out += ForegroundSession(pkg, topStart, end)
        topPkg = null
        topClasses.clear()
    }

    for (ev in sorted) {
        if (ev.ts > endMs) break
        when (ev.type) {
            UsageEventType.RESUMED -> {
                if (topPkg == null) {
                    topPkg = ev.pkg
                    topStart = ev.ts
                    topClasses.clear()
                    ev.className?.let { topClasses.add(it) }
                } else if (ev.pkg == topPkg) {
                    if (ev.className != null) {
                        // 同应用内 Activity 切换：多个 Activity 可同时处于 resumed，保持同一段会话不丢失时长
                        topClasses.add(ev.className)
                    } else {
                        // 无类名信息（旧数据/单测）：保持原有行为，新 RESUMED 立刻重启会话
                        close(ev.ts)
                        topPkg = ev.pkg
                        topStart = ev.ts
                    }
                } else {
                    close(ev.ts)
                    topPkg = ev.pkg
                    topStart = ev.ts
                    topClasses.clear()
                    ev.className?.let { topClasses.add(it) }
                }
            }
            UsageEventType.PAUSED -> {
                if (topPkg == ev.pkg) {
                    if (ev.className != null && topClasses.isNotEmpty()) {
                        topClasses.remove(ev.className)
                        if (topClasses.isEmpty()) close(ev.ts)
                    } else {
                        close(ev.ts)
                    }
                }
            }
            // 熄屏/锁屏/关机：系统不会为当前前台应用补发 PAUSED，必须主动结束当前会话
            UsageEventType.SCREEN_OFF -> close(ev.ts)
        }
    }
    if (topPkg != null) close(endMs)
    return out
}

/**
 * 指定窗口 [fromMs, toMs) 内各包的前台时长（毫秒）：会话与窗口求交集后按包累加。
 * 起点早于窗口的会话从 fromMs 起算，终点晚于 toMs（或未闭合）的会话裁到 toMs。
 */
fun foregroundDurations(events: List<UsageEvent>, fromMs: Long, toMs: Long): Map<String, Long> {
    if (toMs <= fromMs) return emptyMap()
    val out = HashMap<String, Long>()
    for (s in foregroundSessions(events, toMs)) {
        val start = maxOf(s.startMs, fromMs)
        val end = minOf(s.endMs, toMs)
        if (end > start) out[s.pkg] = (out[s.pkg] ?: 0L) + (end - start)
    }
    return out
}