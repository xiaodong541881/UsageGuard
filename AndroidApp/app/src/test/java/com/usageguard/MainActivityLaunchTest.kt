package com.usageguard

import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.usageguard.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 启动回归测试：真机曾出现"秒闪退"——Manifest 里声明的 Activity 名
 * （.MainActivity = com.usageguard.MainActivity）与实际 Kotlin 类
 * （com.usageguard.ui.MainActivity）不一致，启动即 ClassNotFoundException。
 * 这两个测试保证：Manifest 声明的 Activity 与真实类一致，且 MainActivity 可正常启动。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityLaunchTest {

    /** Manifest 中 `android:name` 解析出的 Activity 必须等于真实类的全限定名。 */
    @Test
    fun manifestActivityNameMatchesRealClass() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val info = ctx.packageManager.getActivityInfo(
            ComponentName(ctx, MainActivity::class.java),
            0
        )
        assertEquals("Manifest 声明的 Activity 名与 Kotlin 类不一致会导致启动闪退",
            MainActivity::class.java.name, info.name)
    }

    /** MainActivity 可完整启动（setContent → 导航 → 引导页）而不抛异常。 */
    @Test
    fun mainActivityLaunchesWithoutCrash() {
        ActivityScenario.launch(MainActivity::class.java).use { }
    }
}
