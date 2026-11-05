package com.tvos.manager

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import com.tvos.core.Family
import com.tvos.core.Peers
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w960dp-h540dp-land-xhdpi")
class ScreenshotTest {

    @Before
    fun setUp() {
        assumeTrue(System.getProperty("screenshots") == "1")
        val app = RuntimeEnvironment.getApplication()
        val spm = shadowOf(app.packageManager)
        val t = System.currentTimeMillis()
        for ((pkg, label) in listOf(
            Peers.LAUNCHER to "简桌面", Peers.QUIZ to "每日一练", "com.dangbeimarket" to "当贝市场",
            "com.demo.video" to "影视大全", "com.demo.kidsenglish" to "少儿英语",
        )) {
            spm.installPackage(PackageInfo().apply {
                packageName = pkg
                versionName = "2.0.0"
                firstInstallTime = t
                applicationInfo = ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = label }
            })
        }
        Family.init(app)
        Family.put(Family.PIN, "1234")
        Family.enterParentMode()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }

    private fun snap(a: android.app.Activity, name: String) {
        shadowOf(Looper.getMainLooper()).idle()
        val v = a.window.decorView
        val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun manager() {
        snap(Robolectric.buildActivity(ManagerActivity::class.java).setup().get(), "manager-1")
    }

    @Test
    fun device() {
        // 模拟创维电视，验证档案匹配与指引展示
        org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "BRAND", "skyworth")
        org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "MANUFACTURER", "Skyworth")
        org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "MODEL", "Q53 Pro")
        snap(Robolectric.buildActivity(DeviceActivity::class.java).setup().get(), "device-1")
    }
}
