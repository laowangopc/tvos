package com.jianzhuomian.launcher

import android.os.Bundle
import com.jianzhuomian.core.Family
import com.jianzhuomian.core.Peers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class FamilyTest {

    private fun init() = Family.init(RuntimeEnvironment.getApplication())

    private fun bundle(k: String, v: String, t: Long) = Bundle().apply { putString(k, v); putLong("$k@t", t) }

    @Test
    fun newerValueFromPeerWins_olderIsIgnored() {
        init()
        Family.put(Family.PIN, "1111")
        val now = System.currentTimeMillis()
        Family.merge(bundle(Family.PIN, "2222", now - 60_000)) // 旧的：忽略
        assertEquals("1111", Family.pin)
        Family.merge(bundle(Family.PIN, "3333", now + 60_000)) // 新的：覆盖
        assertEquals("3333", Family.pin)
    }

    @Test
    fun dumpRoundTripsThroughMerge() {
        init()
        Family.put(Family.THEME, "forest")
        val d = Family.dump()
        assertEquals("forest", d.getString(Family.THEME))
        assertTrue(d.getLong("${Family.THEME}@t") > 0)
    }

    @Test
    fun parentModeAndKidApps() {
        init()
        Family.put(Family.PARENT_TIMEOUT, "30")
        Family.enterParentMode()
        assertTrue(Family.isParentMode())
        Family.enterKidMode()
        assertFalse(Family.isParentMode())

        Family.setKidApp("com.demo.a", true)
        assertTrue("com.demo.a" in Family.kidApps())
        Family.setKidApp("com.demo.a", false)
        assertFalse("com.demo.a" in Family.kidApps())
        assertTrue(Peers.QUIZ in Family.kidApps())
    }
}
