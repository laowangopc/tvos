package com.jianzhuomian.quiz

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

    /** 动一动：连续看电视多少分钟后起来活动一下；0 表示关闭 */
    var moveEvery: Int
        get() = sp.getInt("move_every", 30)
        set(v) = sp.edit().putInt("move_every", v).apply()

    // ---- 作息提醒（Bedtime）
    var bedtimeOn: Boolean
        get() = sp.getBoolean("bedtime_on", false)
        set(v) = sp.edit().putBoolean("bedtime_on", v).apply()
    /** 睡觉时间、起床时间（一天里的第几分钟） */
    var bedtimeSleep: Int
        get() = sp.getInt("bedtime_sleep", 21 * 60)
        set(v) = sp.edit().putInt("bedtime_sleep", v).apply()
    var bedtimeWake: Int
        get() = sp.getInt("bedtime_wake", 7 * 60)
        set(v) = sp.edit().putInt("bedtime_wake", v).apply()
    /** 家长临时解锁、听睡前故事：到这个时间之前不锁 */
    var bedtimeFreeUntil: Long
        get() = sp.getLong("bedtime_free_until", 0L)
        set(v) = sp.edit().putLong("bedtime_free_until", v).apply()
    /** 今天提醒过了（Bedtime.warnKey） */
    var bedtimeWarned: String
        get() = sp.getString("bedtime_warned", "")!!
        set(v) = sp.edit().putString("bedtime_warned", v).apply()

    /** 每轮需要答对几道题 */
    var questionsPerUnlock: Int
        get() = sp.getInt("count", 3)
        set(v) = sp.edit().putInt("count", v).apply()

    /** 1..12：一年级..高三 */
    var grade: Int
        get() = sp.getInt("grade", 3)
        set(v) = sp.edit().putInt("grade", v.coerceIn(GRADE_MIN, GRADE_MAX)).apply()

    /** 答题解锁到什么时候（毫秒时间戳） */
    var unlockedUntil: Long
        get() = sp.getLong("unlocked_until", 0L)
        set(v) = sp.edit().putLong("unlocked_until", v).apply()

    /** 家长暂停出题到什么时候；与 unlockedUntil 分开存，开机上锁不会覆盖家长的暂停 */
    var pauseUntil: Long
        get() = sp.getLong("pause_until", 0L)
        set(v) = sp.edit().putLong("pause_until", v).apply()

    /** 每道新题自动读一遍（电视有朗读功能时）。没设置过：学龄前默认打开，其他年级默认关闭 */
    var autoRead: Boolean
        get() = if (sp.contains("auto_read")) sp.getBoolean("auto_read", false) else grade == 0
        set(v) = sp.edit().putBoolean("auto_read", v).apply()

    // ---- 出题占比

    /** 档位：不出 / 少 / 正常 / 多 */
    val WEIGHTS = listOf(0, 1, 2, 4)
    const val NORMAL = 2
    /** 默认就多出的科目：学龄前和一年级的拼音（幼小衔接最要紧的）；二年级起拼音按「正常」出 */
    private val DEFAULT_WEIGHT = mapOf("拼音" to 4)
    private const val DEFAULT_WEIGHT_MAX_GRADE = 1

    /** 每门科目的出题占比档位。没设置过的科目是「正常」；以前关掉的科目算「不出」 */
    fun weight(subject: String): Int {
        val m = weights()
        return m[subject] ?: if (subject in disabledSubjects) 0
        else DEFAULT_WEIGHT[subject]?.takeIf { grade <= DEFAULT_WEIGHT_MAX_GRADE } ?: NORMAL
    }

    fun setWeight(subject: String, w: Int) {
        val m = weights().toMutableMap()
        m[subject] = w
        sp.edit().putString("weights", m.entries.joinToString(",") { "${it.key}:${it.value}" }).apply()
    }

    private fun weights(): Map<String, Int> = (sp.getString("weights", "") ?: "").split(',').mapNotNull {
        val p = it.split(':')
        if (p.size == 2) p[0] to (p[1].toIntOrNull() ?: NORMAL) else null
    }.toMap()

    /** 会员专项科目：免费版不出 */
    val PRO_SUBJECTS = setOf("拼音")

    /** 实际出题用的占比：免费版各科平均，不出会员专项 */
    fun effectiveWeight(subject: String, pro: Boolean): Int =
        if (pro) weight(subject) else if (subject in PRO_SUBJECTS) 0 else NORMAL

    fun effectiveCalcPct(pro: Boolean) = if (pro) mathCalcPct else 65

    /** 数学题里，自动出的计算题占多少（其余是题库里的概念题、应用题）。默认 65% */
    var mathCalcPct: Int
        get() = sp.getInt("math_calc_pct", 65)
        set(v) = sp.edit().putInt("math_calc_pct", v.coerceIn(0, 100)).apply()

    var disabledSubjects: Set<String>
        get() = HashSet(sp.getStringSet("disabled_subjects", emptySet()) ?: emptySet())
        set(v) = sp.edit().putStringSet("disabled_subjects", HashSet(v)).apply()

    var totalCorrect: Int
        get() = sp.getInt("total_correct", 0)
        set(v) = sp.edit().putInt("total_correct", v).apply()

    var totalWrong: Int
        get() = sp.getInt("total_wrong", 0)
        set(v) = sp.edit().putInt("total_wrong", v).apply()

    private fun today() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

    val todayCorrect: Int get() = if (sp.getString("today", "") == today()) sp.getInt("today_correct", 0) else 0
    val todayWrong: Int get() = if (sp.getString("today", "") == today()) sp.getInt("today_wrong", 0) else 0

    fun recordAnswer(correct: Boolean) {
        val (c, w) = todayCorrect to todayWrong
        sp.edit().putString("today", today())
            .putInt("today_correct", if (correct) c + 1 else c)
            .putInt("today_wrong", if (correct) w else w + 1)
            .putInt(if (correct) "total_correct" else "total_wrong", (if (correct) totalCorrect else totalWrong) + 1)
            .apply()
    }

    // ---- 在线题库
    var syncEnabled: Boolean
        get() = sp.getBoolean("sync_enabled", true)
        set(v) = sp.edit().putBoolean("sync_enabled", v).apply()
    var syncUrl: String
        get() = sp.getString("sync_url", null)?.takeIf { it.isNotBlank() } ?: QuestionSync.DEFAULT_URL
        set(v) = sp.edit().putString("sync_url", v).apply()
    var syncVersion: String
        get() = sp.getString("sync_version", "") ?: ""
        set(v) = sp.edit().putString("sync_version", v).apply()
    var syncVersionUrl: String
        get() = sp.getString("sync_version_url", "") ?: ""
        set(v) = sp.edit().putString("sync_version_url", v).apply()
    var syncCount: Int
        get() = sp.getInt("sync_count", 0)
        set(v) = sp.edit().putInt("sync_count", v).apply()
    var syncUpdatedAt: Long
        get() = sp.getLong("sync_updated_at", 0L)
        set(v) = sp.edit().putLong("sync_updated_at", v).apply()
    var syncCheckedAt: Long
        get() = sp.getLong("sync_checked_at", 0L)
        set(v) = sp.edit().putLong("sync_checked_at", v).apply()
    var syncStatus: String
        get() = sp.getString("sync_status", "") ?: ""
        set(v) = sp.edit().putString("sync_status", v).apply()
    var syncOk: Boolean
        get() = sp.getBoolean("sync_ok", true)
        set(v) = sp.edit().putBoolean("sync_ok", v).apply()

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

    /** 真正要不要弹题：家长模式下不出题 */
    fun shouldLock(): Boolean = isLocked() && !com.jianzhuomian.core.Family.isParentMode()

    /** 可以自由使用到什么时候（给桌面显示剩余时间用） */
    fun freeUntil(now: Long = System.currentTimeMillis()): Long = when {
        !enabled -> Long.MAX_VALUE
        isPaused(now) -> pauseUntil
        valid(unlockedUntil, now) -> unlockedUntil
        else -> 0L
    }

    /** 启蒙乐园上课中：到这个时间之前不弹题（只在内存里，进程重启就失效） */
    @Volatile var learningUntil = 0L

    fun learning(now: Long = System.currentTimeMillis()) = now < learningUntil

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
