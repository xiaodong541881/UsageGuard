package com.usageguard.data.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 包清单文本解析器测试：pm list -U -i / dumpsys package packages / launcher / overlay 输出。 */
class InventoryParserTest {

    @Test
    fun `parse pm list with uid and installer`() {
        val out = InventoryParser.parsePmList(
            """
            package:com.android.settings uid=1000
            package:com.tencent.mm installer=com.android.packageinstaller uid=10123
            package:com.xiaomi.shop installer=com.xiaomi.market uid=10234
            package:com.android.shell installer=null uid=2000
            """.trimIndent()
        )
        assertEquals(4, out.size)
        assertEquals(1000 to null, out["com.android.settings"])
        assertEquals(10123 to "com.android.packageinstaller", out["com.tencent.mm"])
        assertEquals(10234 to "com.xiaomi.market", out["com.xiaomi.shop"])
        assertEquals(2000 to null, out["com.android.shell"]) // installer=null 视为无
    }

    @Test
    fun `parse pm list with colon uid separator`() {
        // 真机 pm list packages -U -i 实际输出使用 `uid:<uid>` 冒号分隔（此前正则只认 =，导致清单恒空回退 PM API）
        val out = InventoryParser.parsePmList(
            """
            package:com.tencent.mm installer=null uid:10196
            package:com.xiaomi.market installer=com.xiaomi.market uid:10234
            package:com.android.shell installer=null uid:2000
            """.trimIndent()
        )
        assertEquals(3, out.size)
        assertEquals(10196 to null, out["com.tencent.mm"])
        assertEquals(10234 to "com.xiaomi.market", out["com.xiaomi.market"])
        assertEquals(2000 to null, out["com.android.shell"])
    }

    @Test
    fun `parse launcher list`() {
        val out = InventoryParser.parseLauncherList(
            """
            package:com.android.settings/.Settings
            package:com.tencent.mm/.ui.LauncherUI
            package:com.android.shell
            """.trimIndent()
        )
        assertEquals(setOf("com.android.settings", "com.tencent.mm"), out)
    }

    @Test
    fun `parse launcher list android 14 plus format without package prefix`() {
        // 真机 cmd package query-activities 输出：com.foo/.Activity（没有 package: 前缀、冒号后也没有空格）
        val out = InventoryParser.parseLauncherList(
            """
            com.android.camera/.Camera
            com.tencent.mm/.ui.LauncherUI
            com.android.settings/com.android.settings.homepage.SettingsHomepageActivity
            """.trimIndent()
        )
        assertEquals(setOf("com.android.camera", "com.tencent.mm", "com.android.settings"), out)
    }

    @Test
    fun `parse overlay list both formats`() {
        val newFormat = InventoryParser.parseOverlayList(
            """
            ALL OVERLAYS:
            [overlay] com.android.overlay.foo (target=com.android.settings, category=, isStatic=false, priority=100, enabled=true)
            [overlay] com.android.overlay.bar (target=com.android.systemui, ...)
            """.trimIndent()
        )
        assertEquals(setOf("com.android.overlay.foo", "com.android.overlay.bar"), newFormat)

        val oldFormat = InventoryParser.parseOverlayList(
            """
            com.android.overlay.old (target=com.android.settings)
            """.trimIndent()
        )
        assertEquals(setOf("com.android.overlay.old"), oldFormat)
    }

    @Test
    fun `parse package dump captures classification fields for user 0`() {
        val dump = """
            Packages:
              Package [com.android.settings] (abc123):
                userId=1000
                pkgFlags=[ FLAG_SYSTEM FLAG_HAS_CODE ]
                codePath=/system/priv-app/Settings
                User 0: installed=true hidden=false suspended=false stopped=false enabled=0
                firstInstallTime=2020-01-01 00:00:00
              Package [com.tencent.mm] (def456):
                userId=10123
                pkgFlags=[ FLAG_HAS_CODE ]
                codePath=/data/app/~~x~~/com.tencent.mm-1/base.apk
                User 0: installed=true hidden=false suspended=false stopped=false enabled=0
              Package [com.foo.overlay] (ghi789):
                userId=1000
                pkgFlags=[ FLAG_SYSTEM ]
                overlayTarget=com.android.settings
                codePath=/system/overlay/Foo
                User 0: installed=true hidden=false suspended=false stopped=false enabled=0
              Package [com.disabled.app] (jkl012):
                userId=10299
                pkgFlags=[ FLAG_HAS_CODE ]
                codePath=/data/app/~~y~~/com.disabled.app-1/base.apk
                User 0: installed=true hidden=false suspended=false stopped=true enabled=2
            Shared users:
              SharedUser [android.uid.system] (xyz):
                userId=1000
        """.trimIndent()

        val metas = InventoryParser.parsePackageDump(dump)
        val settings = metas.getValue("com.android.settings")
        assertTrue(settings.system)
        assertEquals("/system/priv-app/Settings", settings.codePath)
        assertEquals(true, settings.enabled)

        val mm = metas.getValue("com.tencent.mm")
        assertFalse(mm.system)
        assertEquals("/data/app/~~x~~/com.tencent.mm-1/base.apk", mm.codePath)

        val overlay = metas.getValue("com.foo.overlay")
        assertTrue(overlay.system)
        assertEquals("com.android.settings", overlay.overlayTarget)

        val disabled = metas.getValue("com.disabled.app")
        assertEquals(false, disabled.enabled) // enabled=2（DISABLED_USER）
        assertEquals(false, disabled.suspended) // 停用 ≠ 挂起
        assertFalse(disabled.updatedSystemApp)
    }

    @Test
    fun `inventory merges lists into snapshots`() {
        val pmList = """
            package:com.android.settings uid=1000
            package:com.tencent.mm installer=com.android.packageinstaller uid=10123
            package:com.xiaomi.shop installer=com.xiaomi.market uid=10234
            package:com.foo.overlay uid=1000
        """.trimIndent()
        val dump = """
            Packages:
              Package [com.android.settings] (abc123):
                userId=1000
                pkgFlags=[ FLAG_SYSTEM ]
                codePath=/system/priv-app/Settings
                User 0: installed=true suspended=false enabled=0
              Package [com.tencent.mm] (def456):
                userId=10123
                pkgFlags=[ FLAG_HAS_CODE ]
                codePath=/data/app/~~x~~/com.tencent.mm-1/base.apk
                User 0: installed=true suspended=false enabled=0
              Package [com.xiaomi.shop] (ghi789):
                userId=10234
                pkgFlags=[ FLAG_HAS_CODE ]
                codePath=/data/app/~~z~~/com.xiaomi.shop-1/base.apk
                User 0: installed=true suspended=false enabled=0
              Package [com.foo.overlay] (jkl012):
                userId=1000
                pkgFlags=[ FLAG_SYSTEM ]
                codePath=/system/overlay/Foo
                User 0: installed=true suspended=false enabled=0
        """.trimIndent()
        val launcher = "package:com.android.settings/.Settings\npackage:com.tencent.mm/.ui.LauncherUI"
        val overlay = "[overlay] com.foo.overlay (target=com.android.settings)"

        val snaps = InventoryParser.inventory(pmList, dump, launcher, overlay)
        assertEquals(4, snaps.size)
        val byPkg = snaps.associateBy { it.pkg }

        assertEquals(AppSource.SYSTEM_PREINSTALLED, byPkg.getValue("com.android.settings").source)
        assertEquals(AppSource.OTHER, byPkg.getValue("com.tencent.mm").source) // 包安装器来源无法区分 → 来源未知
        assertEquals(AppSource.APP_STORE, byPkg.getValue("com.xiaomi.shop").source)
        assertEquals(AppSource.SYSTEM_COMPONENT, byPkg.getValue("com.foo.overlay").source)

        // 六桶之和 == 已安装总数
        val counts = snaps.groupingBy { it.source }.eachCount()
        assertEquals(snaps.size, counts.values.sum())
    }

    @Test
    fun `inventory missing package in dump keeps defaults`() {
        val pmList = "package:com.unknown.extra uid=10345"
        val dump = "Packages:\n  Package [com.android.settings] (abc):\n    codePath=/system/app/Settings\n"
        val snaps = InventoryParser.inventory(pmList, dump, null, null)
        assertEquals(1, snaps.size)
        val s = snaps.first()
        assertEquals("com.unknown.extra", s.pkg)
        assertEquals(10345, s.uid) // dumpsys 缺该包时 uid 以 pm list 为准
        assertFalse(s.system)
        assertTrue(s.enabled)
        assertEquals(AppSource.OTHER, s.source) // 无路径/无标志/无入口 → 其他
    }
}
