package com.jianzhuomian.enlighten

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 成就与奖励：
 * - 奖章：攒星星、学完的课、学完的整门课、连续学习的天数、每日一练答对的题数，到了就发一枚。
 * - 心愿卡：家长定一个心愿（比如「周末去公园」）和要攒的星星数，孩子在乐园里看着进度攒。
 */
object Rewards {
    enum class Kind(val unit: String) { STARS("颗星"), LESSONS("课"), COURSES("门课"), STREAK("天"), QUIZ("题") }

    class Badge(val id: String, val name: String, val kind: Kind, val goal: Int, val img: Int) {
        val desc: String get() = when (kind) {
            Kind.STARS -> "攒到 $goal 颗星"
            Kind.LESSONS -> if (goal == 1) "学完第一课" else "学完 $goal 课"
            Kind.COURSES -> if (goal == 1) "学完一整门课" else "学完 $goal 门课"
            Kind.STREAK -> "连续 $goal 天都来学习"
            Kind.QUIZ -> "每日一练答对 $goal 题"
        }
    }

    val BADGES = listOf(
        Badge("lesson1", "第一课", Kind.LESSONS, 1, R.drawable.badge_lesson1),
        Badge("star10", "小星星", Kind.STARS, 10, R.drawable.badge_star10),
        Badge("streak3", "坚持三天", Kind.STREAK, 3, R.drawable.badge_streak3),
        Badge("lesson10", "爱学习", Kind.LESSONS, 10, R.drawable.badge_lesson10),
        Badge("star30", "星星收集者", Kind.STARS, 30, R.drawable.badge_star30),
        Badge("quiz50", "答题小能手", Kind.QUIZ, 50, R.drawable.badge_quiz50),
        Badge("course1", "闯关成功", Kind.COURSES, 1, R.drawable.badge_course1),
        Badge("streak7", "一周不间断", Kind.STREAK, 7, R.drawable.badge_streak7),
        Badge("star60", "满天星", Kind.STARS, 60, R.drawable.badge_star60),
        Badge("lesson30", "小学霸", Kind.LESSONS, 30, R.drawable.badge_lesson30),
        Badge("star100", "星星大王", Kind.STARS, 100, R.drawable.badge_star100),
        Badge("streak14", "两周小坚持", Kind.STREAK, 14, R.drawable.badge_streak14),
        Badge("quiz200", "答题高手", Kind.QUIZ, 200, R.drawable.badge_quiz200),
        Badge("lesson60", "学习达人", Kind.LESSONS, 60, R.drawable.badge_lesson60),
        Badge("course5", "通关小勇士", Kind.COURSES, 5, R.drawable.badge_course5),
        Badge("star200", "银河小队长", Kind.STARS, 200, R.drawable.badge_star200),
    )

    fun badgeSay(b: Badge) = "你得到了新奖章：${b.name}！"
    const val WISH_DONE = "心愿达成啦！快去找爸爸妈妈兑换吧！"

    /** 会说的话（打包录音） */
    fun phrases(): List<String> = BADGES.map(::badgeSay) + WISH_DONE

    // ---------------------------------------------------------------- 统计

    class Stats(val stars: Int, val lessons: Int, val courses: Int, val streak: Int, val quiz: Int) {
        fun of(k: Kind) = when (k) {
            Kind.STARS -> stars; Kind.LESSONS -> lessons; Kind.COURSES -> courses; Kind.STREAK -> streak; Kind.QUIZ -> quiz
        }
    }

    private fun sp(ctx: Context) = ctx.getSharedPreferences("rewards", Context.MODE_PRIVATE)
    private fun day(d: Date = Date()) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(d)

    /** 今天学了一课（算连续学习天数用） */
    fun studiedToday(ctx: Context) {
        val days = (sp(ctx).getStringSet("days", emptySet()) ?: emptySet()) + day()
        // 只留最近 60 天
        sp(ctx).edit().putStringSet("days", days.sorted().takeLast(60).toSet()).apply()
    }

    /** 连续学习天数：从今天（今天还没学就从昨天）往前数 */
    fun streak(days: Set<String>, today: Date = Date()): Int {
        val c = Calendar.getInstance().apply { time = today }
        if (day(c.time) !in days) c.add(Calendar.DAY_OF_YEAR, -1)
        var n = 0
        while (day(c.time) in days) { n++; c.add(Calendar.DAY_OF_YEAR, -1) }
        return n
    }

    /** quizCorrect：每日一练累计答对（跨应用查，要在后台线程里拿） */
    fun stats(ctx: Context, quizCorrect: Int): Stats {
        val p = ctx.getSharedPreferences("progress", Context.MODE_PRIVATE).all
        val stars = p.values.sumOf { (it as? Int) ?: 0 }
        // 小游戏的星星算进总星数，但不算「学完几课」
        val done = p.filterValues { ((it as? Int) ?: 0) > 0 }.keys.filterNot { it.startsWith("game-") }.toSet()
        val courses = Learning.courses(ctx).count { c -> c.lessons.isNotEmpty() && c.lessons.all { it.id in done } }
        return Stats(stars, done.size, courses, streak(sp(ctx).getStringSet("days", emptySet()) ?: emptySet()), quizCorrect)
    }

    fun earned(ctx: Context): Set<String> = sp(ctx).getStringSet("badges", emptySet()) ?: emptySet()

    /** 新拿到的奖章（并记下来） */
    fun check(ctx: Context, s: Stats): List<Badge> {
        val have = earned(ctx)
        val new = BADGES.filter { it.id !in have && s.of(it.kind) >= it.goal }
        if (new.isNotEmpty()) sp(ctx).edit().putStringSet("badges", have + new.map { it.id }).apply()
        return new
    }

    /** 还没拿到的奖章：还差多少 */
    fun remaining(b: Badge, s: Stats) = "还差 ${(b.goal - s.of(b.kind)).coerceAtLeast(0)} ${b.kind.unit}"

    // ---------------------------------------------------------------- 心愿卡

    class Wish(val text: String, val goal: Int, val startStars: Int) {
        fun got(stars: Int) = (stars - startStars).coerceIn(0, goal)
        fun done(stars: Int) = got(stars) >= goal
    }

    val WISH_PRESETS = listOf("去公园玩一次", "吃一个冰淇淋", "买一本新绘本", "周末看一场电影", "买一个小玩具", "全家去郊游")
    val WISH_GOALS = listOf(20, 50, 100, 200)

    fun wish(ctx: Context): Wish? {
        val t = sp(ctx).getString("wish", null) ?: return null
        return Wish(t, sp(ctx).getInt("wish_goal", 50), sp(ctx).getInt("wish_start", 0))
    }

    /** 从现在的星星数开始攒 */
    fun setWish(ctx: Context, text: String, goal: Int, currentStars: Int) {
        sp(ctx).edit().putString("wish", text).putInt("wish_goal", goal).putInt("wish_start", currentStars)
            .putBoolean("wish_announced", false).apply()
    }

    fun clearWish(ctx: Context) = sp(ctx).edit().remove("wish").apply()

    /** 心愿达成只庆祝一次 */
    fun announceWishOnce(ctx: Context, stars: Int): Boolean {
        val w = wish(ctx) ?: return false
        if (!w.done(stars) || sp(ctx).getBoolean("wish_announced", false)) return false
        sp(ctx).edit().putBoolean("wish_announced", true).apply()
        return true
    }
}
