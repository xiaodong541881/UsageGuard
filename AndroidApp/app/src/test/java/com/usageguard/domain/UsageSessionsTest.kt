package com.usageguard.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 全 App 屏幕使用时长统一算法（顶层前台会话）纯函数测试。 */
class UsageSessionsTest {

    private fun res(ts: Long, pkg: String) = UsageEvent(ts, pkg, UsageEventType.RESUMED)
    private fun pause(ts: Long, pkg: String) = UsageEvent(ts, pkg, UsageEventType.PAUSED)

    @Test
    fun simpleResumePause_yieldsOneSession() {
        val sessions = foregroundSessions(listOf(res(1_000, "com.a"), pause(6_000, "com.a")), 10_000)
        assertEquals(listOf(ForegroundSession("com.a", 1_000, 6_000)), sessions)
    }

    @Test
    fun latePauseFromOldPackage_doesNotKillCurrentTopSession() {
        // 旧算法：A 的 PAUSED 一出现就把全局 lastResume 清空，B 的 10s-60s 整段丢失
        val events = listOf(
            res(0, "com.a"),
            res(10_000, "com.b"),
            pause(20_000, "com.a"), // 迟到的旧包 PAUSED，应忽略
            pause(60_000, "com.b"),
        )
        val sessions = foregroundSessions(events, 60_000)
        assertEquals(listOf("com.a" to 10_000L, "com.b" to 50_000L), sessions.map { it.pkg to (it.endMs - it.startMs) })
    }

    @Test
    fun newResumeClosesPreviousTop() {
        val events = listOf(
            res(0, "com.a"),
            res(1_000, "com.b"),
            res(5_000, "com.a"),
            pause(9_000, "com.a"),
        )
        val durations = foregroundDurations(events, 0, 10_000)
        // A：0-1s（被 B 的 RESUME 截断）+ 5-9s = 5s
        assertEquals(5_000L, durations["com.a"])
        assertEquals(4_000L, durations["com.b"])
    }

    @Test
    fun endMsClosesUnclosedTailSession() {
        val sessions = foregroundSessions(listOf(res(1_000, "com.a")), 9_000)
        assertEquals(listOf(ForegroundSession("com.a", 1_000, 9_000)), sessions)
    }

    @Test
    fun eventsAfterEndMsAreIgnoredAndTailStopsAtEndMs() {
        val sessions = foregroundSessions(
            listOf(res(1_000, "com.a"), pause(20_000, "com.a")),
            endMs = 10_000,
        )
        assertEquals(listOf(ForegroundSession("com.a", 1_000, 10_000)), sessions)
    }

    @Test
    fun adjacentResumesSamePackageStayContinuous() {
        val events = listOf(res(0, "com.a"), res(1_000, "com.a"), pause(3_000, "com.a"))
        val durations = foregroundDurations(events, 0, 10_000)
        assertEquals(3_000L, durations["com.a"])
    }

    @Test
    fun durationsAreClippedToWindow() {
        val events = listOf(res(0, "com.a"), pause(20_000, "com.a"))
        assertEquals(5_000L, foregroundDurations(events, 5_000, 10_000)["com.a"])
        assertTrue(foregroundDurations(events, 30_000, 40_000).isEmpty())
    }

    @Test
    fun emptyOrZeroWindowYieldsNothing() {
        assertTrue(foregroundSessions(emptyList(), 10_000).isEmpty())
        assertTrue(foregroundSessions(listOf(res(1_000, "com.a")), 0).isEmpty())
        assertTrue(foregroundDurations(listOf(res(1_000, "com.a")), 5_000, 5_000).isEmpty())
    }
}