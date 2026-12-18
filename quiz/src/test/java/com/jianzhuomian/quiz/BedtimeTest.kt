package com.jianzhuomian.quiz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BedtimeTest {
    private fun m(h: Int, min: Int = 0) = h * 60 + min
    private val S = Bedtime.State.SLEEP; private val W = Bedtime.State.WARN; private val A = Bedtime.State.AWAKE

    @Test fun windowCrossesMidnight() {
        val sleep = m(21); val wake = m(7)
        assertEquals(A, Bedtime.state(m(20, 30), sleep, wake))
        assertEquals("睡前 10 分钟提醒", W, Bedtime.state(m(20, 50), sleep, wake))
        assertEquals(S, Bedtime.state(m(21), sleep, wake))
        assertEquals(S, Bedtime.state(m(23, 59), sleep, wake))
        assertEquals(S, Bedtime.state(m(3), sleep, wake))
        assertEquals("到起床时间就不锁", A, Bedtime.state(m(7), sleep, wake))
        assertEquals(A, Bedtime.state(m(12), sleep, wake))
    }

    @Test fun windowSameDay() {
        // 午睡：13:00～15:00
        assertEquals(S, Bedtime.state(m(14), m(13), m(15)))
        assertEquals(W, Bedtime.state(m(12, 55), m(13), m(15)))
        assertEquals(A, Bedtime.state(m(15, 1), m(13), m(15)))
    }

    @Test fun offUnlockAndRemote() {
        Prefs.init(RuntimeEnvironment.getApplication())
        Prefs.bedtimeOn = false
        assertEquals("没开就不管", A, Bedtime.current(minutes = m(22)))
        assertTrue(RemoteSync.apply("set_bedtime", m(20, 30)))
        assertTrue(Prefs.bedtimeOn); assertEquals(m(20, 30), Prefs.bedtimeSleep)
        assertTrue(RemoteSync.apply("set_wake", m(6, 30)))
        assertEquals(S, Bedtime.current(minutes = m(22)))
        val now = System.currentTimeMillis()
        assertTrue(RemoteSync.apply("bedtime_free", 30, now))
        assertEquals("临时解锁的时候不锁", A, Bedtime.current(now + 60_000, m(22)))
        assertEquals(S, Bedtime.current(now + 31 * 60_000, m(22)))
        assertFalse(RemoteSync.apply("set_bedtime", 24 * 60))
        assertTrue(RemoteSync.apply("set_bedtime", -1))
        assertFalse(Prefs.bedtimeOn)
    }
}
