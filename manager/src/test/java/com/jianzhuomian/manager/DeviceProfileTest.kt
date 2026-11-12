package com.jianzhuomian.manager

import com.jianzhuomian.core.Device
import com.jianzhuomian.core.DeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DeviceProfileTest {

    private val ctx get() = RuntimeEnvironment.getApplication()

    private fun setBuild(brand: String, mfr: String, model: String) {
        ReflectionHelpers.setStaticField(android.os.Build::class.java, "BRAND", brand)
        ReflectionHelpers.setStaticField(android.os.Build::class.java, "MANUFACTURER", mfr)
        ReflectionHelpers.setStaticField(android.os.Build::class.java, "MODEL", model)
    }

    @Test
    fun matchesSkyworthAndHisense() {
        setBuild("skyworth", "Skyworth", "Q53")
        assertTrue(DeviceProfile.match(ctx)!!.name.contains("创维"))

        setBuild("Hisense", "Hisense", "HZ55")
        DeviceProfile.reload()
        assertTrue(DeviceProfile.match(ctx)!!.name.contains("海信"))
    }

    @Test
    fun unknownDeviceFallsBackToGeneric() {
        setBuild("acme", "Acme", "Z1")
        DeviceProfile.reload()
        val p = DeviceProfile.match(ctx)
        assertNotNull(p)
        assertTrue("通用兜底应包含 home 指引", p!!.steps.containsKey("home"))
    }

    @Test
    fun everyProfileHasGuidance() {
        setBuild("acme", "Acme", "Z1")
        DeviceProfile.reload()
        for (p in DeviceProfile.all(ctx)) {
            assertTrue("${p.name} 应至少有一条指引", p.steps.isNotEmpty())
        }
    }

    @Test
    fun reportIncludesKeyFields() {
        setBuild("skyworth", "Skyworth", "Q53 Pro")
        DeviceProfile.reload()
        val r = Device.report(ctx)
        assertTrue(r.contains("Q53 Pro"))
        assertTrue(r.contains("创维"))
        assertTrue(r.contains("matchKey"))
    }
}
