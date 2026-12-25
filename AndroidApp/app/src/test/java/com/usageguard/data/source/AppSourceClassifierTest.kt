package com.usageguard.data.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.6.0 六桶分类器规则测试（纯 JVM，规则示例包名仅作样例，不做特判）。 */
class AppSourceClassifierTest {

    private fun input(
        sourceDir: String? = null,
        systemFlags: Boolean = false,
        overlayTarget: String? = null,
        isOverlay: Boolean = false,
        sharedUserId: String? = null,
        uid: Int = -1,
        hasLauncher: Boolean = false,
        installer: String? = null,
    ) = AppSourceInput(sourceDir, systemFlags, overlayTarget, isOverlay, sharedUserId, uid, hasLauncher, installer)

    // ---- 1. 系统模块：APEX ----

    @Test
    fun `apex module is system module`() {
        assertEquals(
            AppSource.SYSTEM_MODULE,
            AppSourceClassifier.classify(input(sourceDir = "/apex/com.android.art/javalib/", systemFlags = true)),
        )
    }

    // ---- 2. 系统组件：overlay / 共享系统 UID / 系统分区无启动入口 ----

    @Test
    fun `overlay package is system component`() {
        assertEquals(
            AppSource.SYSTEM_COMPONENT,
            AppSourceClassifier.classify(input(sourceDir = "/system/overlay/foo.apk", overlayTarget = "com.android.settings")),
        )
        // cmd overlay list 命中（overlayTarget 缺失时的补充信号）
        assertEquals(
            AppSource.SYSTEM_COMPONENT,
            AppSourceClassifier.classify(input(sourceDir = "/system/app/Foo", isOverlay = true, hasLauncher = true)),
        )
    }

    @Test
    fun `shared system uid under 10000 is system component`() {
        assertEquals(
            AppSource.SYSTEM_COMPONENT,
            AppSourceClassifier.classify(
                input(sourceDir = "/system/app/Foo", systemFlags = true, sharedUserId = "android.uid.system", uid = 1000, hasLauncher = true),
            ),
        )
        // 共享 UID 但 uid>=10000（如第三方共享 UID）不按此规则归组件
        assertEquals(
            AppSource.SYSTEM_PREINSTALLED,
            AppSourceClassifier.classify(
                input(sourceDir = "/system/app/Foo", systemFlags = true, sharedUserId = "com.foo.shared", uid = 10016, hasLauncher = true),
            ),
        )
    }

    @Test
    fun `system package without launcher is system component`() {
        assertEquals(
            AppSource.SYSTEM_COMPONENT,
            AppSourceClassifier.classify(input(sourceDir = "/system/app/Provider", systemFlags = true, hasLauncher = false)),
        )
    }

    // ---- 3. 系统预装 ----

    @Test
    fun `system package with launcher is preinstalled`() {
        assertEquals(
            AppSource.SYSTEM_PREINSTALLED,
            AppSourceClassifier.classify(input(sourceDir = "/system/app/Foo", systemFlags = true, hasLauncher = true)),
        )
        // 系统分区判定（flags 缺失时按路径）
        assertEquals(
            AppSource.SYSTEM_PREINSTALLED,
            AppSourceClassifier.classify(input(sourceDir = "/product/app/Bar", hasLauncher = true)),
        )
        // 已更新系统应用（FLAG_UPDATED_SYSTEM_APP）仍是系统预装
        assertEquals(
            AppSource.SYSTEM_PREINSTALLED,
            AppSourceClassifier.classify(input(sourceDir = "/data/app/com.foo-1/base.apk", systemFlags = true, hasLauncher = true)),
        )
    }

    // ---- 4. 应用商店 ----

    @Test
    fun `store installers map to app store`() {
        for (store in AppSourceClassifier.STORE_INSTALLERS) {
            assertEquals(
                "installer=$store",
                AppSource.APP_STORE,
                AppSourceClassifier.classify(input(sourceDir = "/data/app/com.a-1/base.apk", installer = store)),
            )
        }
    }

    // ---- 5. 自行安装 / 来源未知：非系统 + /data/app ----

    @Test
    fun `data app with store package installer or missing installer is unknown`() {
        // 未知来源（null）
        assertEquals(
            AppSource.OTHER,
            AppSourceClassifier.classify(input(sourceDir = "/data/app/com.a-1/base.apk", installer = null)),
        )
        // 包安装器（含 HyperOS/MIUI 与 AOSP 包装链）无法区分商店/本地来源 → 来源未知
        assertEquals(
            AppSource.OTHER,
            AppSourceClassifier.classify(input(sourceDir = "/data/app/com.a-1/base.apk", installer = "com.android.packageinstaller")),
        )
        assertEquals(
            AppSource.OTHER,
            AppSourceClassifier.classify(input(sourceDir = "/data/app/com.a-1/base.apk", installer = "com.miui.packageinstaller")),
        )
        // 明确 adb/shell 来源 → 自行安装
        assertEquals(
            AppSource.SIDELOADED,
            AppSourceClassifier.classify(input(sourceDir = "/data/app/com.a-1/base.apk", installer = "com.android.shell")),
        )
        // 非商店 installer（白名单外，如文件管理器）
        assertEquals(
            AppSource.SIDELOADED,
            AppSourceClassifier.classify(input(sourceDir = "/data/app/com.a-1/base.apk", installer = "com.example.installer")),
        )
    }

    @Test
    fun `hyperos store install is app store and miui package installer is unknown`() {
        val store = AppSourceClassifier.classify(
            input(sourceDir = "/data/app/~~abc==/com.example-1/base.apk", installer = "com.xiaomi.market")
        )
        assertEquals(AppSource.APP_STORE, store)
        val unknown = AppSourceClassifier.classify(
            input(
                sourceDir = "/data/app/~~abc==/com.example-1/base.apk",
                installer = "com.miui.packageinstaller",
                systemFlags = false,
            )
        )
        assertEquals(AppSource.OTHER, unknown)
        assertEquals("来源未知", unknown.label)
    }

    // ---- 6. 其他：无法判定 ----

    @Test
    fun `unclassifiable installs fall to other`() {
        // 非系统分区且非 /data/app
        assertEquals(AppSource.OTHER, AppSourceClassifier.classify(input(sourceDir = "/mnt/expand/apps/com.a/base.apk")))
        // 路径缺失且非系统、无 installer
        assertEquals(AppSource.OTHER, AppSourceClassifier.classify(input(sourceDir = null)))
        assertEquals(AppSource.OTHER, AppSourceClassifier.classify(input(sourceDir = "", installer = null)))
    }

    // ---- 互斥与全函数：六桶互斥且总和 == 输入总数 ----

    @Test
    fun `six buckets are mutually exclusive and cover all inputs`() {
        val samples = listOf(
            input(sourceDir = "/apex/com.android.art/javalib/") to AppSource.SYSTEM_MODULE,
            input(sourceDir = "/system/app/Foo", systemFlags = true, hasLauncher = true) to AppSource.SYSTEM_PREINSTALLED,
            input(sourceDir = "/system/app/Foo", overlayTarget = "com.android.settings") to AppSource.SYSTEM_COMPONENT,
            input(sourceDir = "/system/app/Foo", systemFlags = true, sharedUserId = "android.uid.system", uid = 1000) to AppSource.SYSTEM_COMPONENT,
            input(sourceDir = "/system/app/Provider", systemFlags = true, hasLauncher = false) to AppSource.SYSTEM_COMPONENT,
            input(sourceDir = "/data/app/com.a-1/base.apk", installer = "com.xiaomi.market") to AppSource.APP_STORE,
            input(sourceDir = "/data/app/com.a-1/base.apk", installer = "com.android.vending") to AppSource.APP_STORE,
            input(sourceDir = "/data/app/com.a-1/base.apk", installer = null) to AppSource.OTHER,
            input(sourceDir = "/data/app/com.a-1/base.apk", installer = "com.android.packageinstaller") to AppSource.OTHER,
            input(sourceDir = "/data/app/com.a-1/base.apk", installer = "com.miui.packageinstaller") to AppSource.OTHER,
            input(sourceDir = "/data/app/com.a-1/base.apk", installer = "com.android.shell") to AppSource.SIDELOADED,
            input(sourceDir = "/mnt/expand/apps/com.a/base.apk") to AppSource.OTHER,
            input(sourceDir = null) to AppSource.OTHER,
        )
        // 每个输入恰好落一个桶，且与期望一致
        for ((sample, expected) in samples) {
            assertEquals("分类错误: ${sample.sourceDir}", expected, AppSourceClassifier.classify(sample))
        }
        // 六桶之和 == 输入总数（互斥 + 全覆盖）
        val counts = samples.map { AppSourceClassifier.classify(it.first) }.groupingBy { it }.eachCount()
        assertEquals(samples.size, counts.values.sum())
        for (bucket in AppSource.entries) {
            val expected = samples.count { it.second == bucket }
            assertEquals("桶 ${bucket.name} 数量不符", expected, counts[bucket] ?: 0)
        }
    }

    @Test
    fun `store installer beats data path but system beats store`() {
        // 系统包即使 installer 是商店也按系统规则（预装/组件）
        assertEquals(
            AppSource.SYSTEM_PREINSTALLED,
            AppSourceClassifier.classify(
                input(sourceDir = "/system/app/Foo", systemFlags = true, hasLauncher = true, installer = "com.android.vending"),
            ),
        )
    }

    @Test
    fun `partitions list covers known system paths`() {
        for (p in AppSourceClassifier.SYSTEM_PARTITIONS) {
            assertTrue("$p 应判为系统分区", AppSourceClassifier.inSystemPartition("$p" + "app/Foo"))
        }
        assertTrue(!AppSourceClassifier.inSystemPartition("/data/app/com.a-1/base.apk"))
        assertTrue(!AppSourceClassifier.inSystemPartition("/apex/com.android.art/javalib/"))
    }
}
