package com.jianzhuomian.enlighten

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.text.SimpleDateFormat
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class RewardsTest {
    private val f = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    @Test fun streakCountsBackFromTodayOrYesterday() {
        val today = f.parse("2026-12-08")!!
        assertEquals(3, Rewards.streak(setOf("2026-12-06", "2026-12-07", "2026-12-08"), today))
        assertEquals("今天还没学：从昨天往前数", 2, Rewards.streak(setOf("2026-12-06", "2026-12-07"), today))
        assertEquals("中间断了一天", 1, Rewards.streak(setOf("2026-12-05", "2026-12-07"), today))
        assertEquals(0, Rewards.streak(setOf("2026-12-01"), today))
    }

    @Test fun badgesAreEarnedOnceWhenGoalReached() {
        val ctx = RuntimeEnvironment.getApplication()
        val few = Rewards.Stats(stars = 12, lessons = 4, courses = 0, streak = 1, quiz = 10)
        assertEquals(setOf("lesson1", "star10"), Rewards.check(ctx, few).map { it.id }.toSet())
        assertTrue("拿过的不再发", Rewards.check(ctx, few).isEmpty())
        val more = Rewards.Stats(stars = 35, lessons = 11, courses = 1, streak = 3, quiz = 60)
        assertEquals(setOf("star30", "lesson10", "course1", "streak3", "quiz50"), Rewards.check(ctx, more).map { it.id }.toSet())
        assertEquals("还差 25 颗星", Rewards.remaining(Rewards.BADGES.first { it.id == "star60" }, more))
    }

    @Test fun wishCountsStarsFromWhenItWasSet() {
        val ctx = RuntimeEnvironment.getApplication()
        Rewards.setWish(ctx, "去公园玩一次", 20, currentStars = 40)
        val w = Rewards.wish(ctx)!!
        assertEquals(5, w.got(45))
        assertFalse(w.done(59))
        assertTrue(w.done(60))
        assertFalse("没攒够不庆祝", Rewards.announceWishOnce(ctx, 50))
        assertTrue(Rewards.announceWishOnce(ctx, 60))
        assertFalse("只庆祝一次", Rewards.announceWishOnce(ctx, 61))
        Rewards.clearWish(ctx)
        assertEquals(null, Rewards.wish(ctx))
    }

    @Test fun badgesUniqueAndVoiced() {
        assertEquals(16, Rewards.BADGES.map { it.id }.toSet().size)
        assertTrue(Phrases.common().containsAll(Rewards.phrases()))
    }
}
