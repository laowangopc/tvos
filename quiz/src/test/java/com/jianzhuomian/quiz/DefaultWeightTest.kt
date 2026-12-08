package com.jianzhuomian.quiz

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** 拼音默认「多」只给学龄前和一年级；二年级起按「正常」，家长设置过的以设置为准 */
@RunWith(RobolectricTestRunner::class)
class DefaultWeightTest {
    @Test fun pinyinMoreOnlyForYoungKids() {
        Prefs.init(RuntimeEnvironment.getApplication())
        Prefs.grade = 0; assertEquals(4, Prefs.weight("拼音"))
        Prefs.grade = 1; assertEquals(4, Prefs.weight("拼音"))
        Prefs.grade = 2; assertEquals(Prefs.NORMAL, Prefs.weight("拼音"))
        Prefs.grade = 3; assertEquals(Prefs.NORMAL, Prefs.weight("语文"))
        Prefs.setWeight("拼音", 1)
        assertEquals(1, Prefs.weight("拼音"))
    }
}
