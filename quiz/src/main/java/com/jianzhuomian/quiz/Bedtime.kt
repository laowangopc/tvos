package com.jianzhuomian.quiz

import java.util.Calendar

/**
 * 作息提醒：到了睡觉时间，电视锁住、显示「该睡觉啦」，一直到起床时间。
 * - 睡前 [WARN_MIN] 分钟先提醒一次
 * - 只在孩子模式下生效；家长输入密码可以临时解锁
 * - 锁屏上可以选「听个睡前故事再睡」：打开启蒙乐园的睡前模式，这段时间（[STORY_GRACE_MIN] 分钟）不锁
 * 时间都按「一天里的第几分钟」算，睡觉时间可以跨过半夜（21:00～7:00）。
 */
object Bedtime {
    const val WARN_MIN = 10
    const val STORY_GRACE_MIN = 20
    /** 家长临时解锁多久 */
    const val PARENT_UNLOCK_MIN = 30

    /** 设置里能选的睡觉、起床时间（分钟） */
    val SLEEP_CHOICES = (19 * 60..23 * 60 step 30).toList()
    val WAKE_CHOICES = (5 * 60..9 * 60 step 30).toList()

    enum class State { AWAKE, WARN, SLEEP }

    fun hm(min: Int) = "%d:%02d".format(min / 60, min % 60)

    /** 现在（一天里的第几分钟）处在哪个阶段 */
    fun state(now: Int, sleep: Int, wake: Int): State {
        val inSleep = if (sleep < wake) now in sleep until wake else now >= sleep || now < wake
        if (inSleep) return State.SLEEP
        val untilSleep = ((sleep - now) + 24 * 60) % (24 * 60)
        return if (untilSleep in 1..WARN_MIN) State.WARN else State.AWAKE
    }

    fun nowMinutes(cal: Calendar = Calendar.getInstance()) = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

    /** 当前状态（考虑开关、家长临时解锁、听睡前故事的宽限） */
    fun current(nowMs: Long = System.currentTimeMillis(), minutes: Int = nowMinutes()): State {
        if (!Prefs.bedtimeOn) return State.AWAKE
        val s = state(minutes, Prefs.bedtimeSleep, Prefs.bedtimeWake)
        if (s == State.SLEEP && nowMs < Prefs.bedtimeFreeUntil) return State.AWAKE
        return s
    }

    /** 今天提醒过没有（按睡觉那天算：凌晨也算前一天的） */
    fun warnKey(cal: Calendar = Calendar.getInstance()) = "%d-%d".format(cal.get(Calendar.YEAR), cal.get(Calendar.DAY_OF_YEAR))

    const val WARN_TEXT = "还有 10 分钟就该睡觉啦"
    fun sleepText(wake: Int) = "该睡觉啦，明天 ${hm(wake)} 再见"
}
