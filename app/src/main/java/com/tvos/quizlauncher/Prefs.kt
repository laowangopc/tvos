package com.tvos.quizlauncher

import android.content.Context
import android.content.SharedPreferences

/** 所有设置与解锁状态。只存本机，不联网。 */
object Prefs {
    private lateinit var sp: SharedPreferences

    /** 防止有人把系统时间往回调来"续命"：解锁截止时间离现在超过这个值就视为无效。 */
    private const val MAX_AHEAD_MS = 26L * 60 * 60 * 1000

    fun init(ctx: Context) {
        if (!::sp.isInitialized) {
            sp = ctx.applicationContext.getSharedPreferences("quiz_launcher", Context.MODE_PRIVATE)
        }
    }

    var enabled: Boolean
        get() = sp.getBoolean("enabled", true)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    var lockOnBoot: Boolean
        get() = sp.getBoolean("lock_on_boot", true)
        set(v) = sp.edit().putBoolean("lock_on_boot", v).apply()

    /** 每轮答对后可以使用多少分钟 */
    var intervalMin: Int
        get() = sp.getInt("interval", 30)
        set(v) = sp.edit().putInt("interval", v).apply()

    /** 每轮需要答对几道题 */
    var questionsPerUnlock: Int
        get() = sp.getInt("count", 3)
        set(v) = sp.edit().putInt("count", v).apply()

    /** 1..12：一年级..高三 */
    var grade: Int
        get() = sp.getInt("grade", 3)
        set(v) = sp.edit().putInt("grade", v.coerceIn(1, 12)).apply()

    var pin: String?
        get() = sp.getString("pin", null)
        set(v) = sp.edit().putString("pin", v).apply()

    /** 答题解锁到什么时候（毫秒时间戳） */
    var unlockedUntil: Long
        get() = sp.getLong("unlocked_until", 0L)
        set(v) = sp.edit().putLong("unlocked_until", v).apply()

    /** 家长暂停出题到什么时候；与 unlockedUntil 分开存，开机上锁不会覆盖家长的暂停 */
    var pauseUntil: Long
        get() = sp.getLong("pause_until", 0L)
        set(v) = sp.edit().putLong("pause_until", v).apply()

    var disabledSubjects: Set<String>
        get() = HashSet(sp.getStringSet("disabled_subjects", emptySet()) ?: emptySet())
        set(v) = sp.edit().putStringSet("disabled_subjects", HashSet(v)).apply()

    /** 桌面上显示的应用包名 */
    var whitelist: Set<String>
        get() = HashSet(sp.getStringSet("whitelist", emptySet()) ?: emptySet())
        set(v) = sp.edit().putStringSet("whitelist", HashSet(v)).apply()

    var totalCorrect: Int
        get() = sp.getInt("total_correct", 0)
        set(v) = sp.edit().putInt("total_correct", v).apply()

    var totalWrong: Int
        get() = sp.getInt("total_wrong", 0)
        set(v) = sp.edit().putInt("total_wrong", v).apply()

    fun recent(): List<String> =
        (sp.getString("recent", "") ?: "").split('\n').filter { it.isNotEmpty() }

    fun pushRecent(id: String) {
        val l = (recent() + id).takeLast(200)
        sp.edit().putString("recent", l.joinToString("\n")).apply()
    }

    private fun valid(until: Long, now: Long) = until > now && until - now < MAX_AHEAD_MS

    fun isPaused(now: Long = System.currentTimeMillis()) = valid(pauseUntil, now)

    fun isLocked(now: Long = System.currentTimeMillis()): Boolean =
        enabled && !valid(unlockedUntil, now) && !isPaused(now)

    fun unlockFor(minutes: Int) {
        unlockedUntil = System.currentTimeMillis() + minutes * 60_000L
    }

    fun pauseFor(minutes: Int) {
        pauseUntil = System.currentTimeMillis() + minutes * 60_000L
    }

    fun lockNow() {
        unlockedUntil = 0L
        pauseUntil = 0L
    }
}
