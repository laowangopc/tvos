package com.jianzhuomian.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.widget.Toast

/** 本套应用的包名 */
object Peers {
    const val LAUNCHER = "com.jianzhuomian.launcher"
    const val QUIZ = "com.jianzhuomian.quiz"
    const val MANAGER = "com.jianzhuomian.manager"
    const val ENLIGHTEN = "com.jianzhuomian.enlighten"
    val ALL = listOf(LAUNCHER, QUIZ, MANAGER, ENLIGHTEN)

    const val EXTRA_UNINSTALL = "com.jianzhuomian.extra.UNINSTALL"
    const val EXTRA_MEMBER = "com.jianzhuomian.extra.MEMBER"
    const val EXTRA_ONECLICK = "com.jianzhuomian.extra.ONECLICK"

    fun installed(ctx: Context, pkg: String) = try {
        ctx.packageManager.getPackageInfo(pkg, 0); true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /** 向答题应用查询状态；没装答题应用时返回 null */
    fun quizStatus(): QuizStatus? = Family.call(QUIZ, "quiz_status")?.let { QuizStatus(it) }

    /** 修改答题设置（年级 grade、间隔 interval、题数 need、开关 enabled） */
    fun quizConfig(cfg: Bundle): Boolean = Family.call(QUIZ, "quiz_config", cfg) != null

    /** 启蒙乐园的学习日记（JSON），给家长的每周报告用；没装启蒙乐园时返回 null。会冷启动它，请在后台线程调用 */
    fun kidReport(): String? = Family.call(ENLIGHTEN, "kid_report")?.getString("json")

    fun openQuiz(ctx: Context) = start(ctx, QUIZ, "$QUIZ.QuizActivity")

    fun openEnlighten(ctx: Context) = start(ctx, ENLIGHTEN, "$ENLIGHTEN.HomeActivity")

    /** 作息提醒的锁屏（每日一练里） */
    fun openBedtime(ctx: Context) = start(ctx, QUIZ, "$QUIZ.BedtimeActivity")

    /** 启蒙乐园直接开始睡前模式（作息锁屏上「听个睡前故事再睡」） */
    fun openBedtimeStories(ctx: Context) = start(ctx, ENLIGHTEN, "$ENLIGHTEN.StoryListActivity") { putExtra("auto_bedtime", true) }

    /** 启蒙乐园正在上课：这段时间答题守护不弹题（每 30 秒续一次，停下 90 秒后失效） */
    fun learning(): Boolean = Family.call(QUIZ, "learning") != null

    /** 启蒙乐园学完一课：算答完一轮题，可以看电视。返回解锁的分钟数，没装答题应用时返回 null */
    fun lessonDone(): Int? = Family.call(QUIZ, "lesson_done")?.getInt("minutes")

    fun openManager(ctx: Context, uninstall: String? = null) = start(ctx, MANAGER, "$MANAGER.ManagerActivity") {
        if (uninstall != null) putExtra(EXTRA_UNINSTALL, uninstall)
    }

    /** 在电视管家里做「一键开启」（悬浮窗、无障碍守护、默认桌面、后台白名单），不需要电脑 */
    fun openOneClick(ctx: Context): Boolean = start(ctx, MANAGER, "$MANAGER.ManagerActivity") { putExtra(EXTRA_ONECLICK, true) }

    /** 打开「家长会员」页（在电视管家里） */
    fun openMember(ctx: Context): Boolean =
        if (ctx.packageName == MANAGER) start(ctx, MANAGER, "$MANAGER.MemberActivity")
        else start(ctx, MANAGER, "$MANAGER.ManagerActivity") { putExtra(EXTRA_MEMBER, true) }

    private fun start(ctx: Context, pkg: String, cls: String, cfg: Intent.() -> Unit = {}): Boolean = try {
        ctx.startActivity(Intent().setComponent(ComponentName(pkg, cls)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply(cfg))
        true
    } catch (_: Exception) {
        false
    }
}

class QuizStatus(b: Bundle) {
    val locked = b.getBoolean("locked")
    val enabled = b.getBoolean("enabled")
    val paused = b.getBoolean("paused")
    val freeUntil = b.getLong("free_until")
    val need = b.getInt("need")
    val todayCorrect = b.getInt("today_correct")
    val todayWrong = b.getInt("today_wrong")
    val interval = b.getInt("interval", 30)
    val grade = b.getInt("grade", 3)
    /** 每日一练累计答对多少题（老版本的答题应用没有这一项，算 0） */
    val totalCorrect = b.getInt("total_correct", 0)
    /** 到了睡觉时间（作息提醒），要锁住电视 */
    val bedtime = b.getBoolean("bedtime", false)
}

class AppEntry(
    val pkg: String,
    val label: String,
    val banner: Drawable?,
    val icon: Drawable?,
    val system: Boolean,
    val category: Int,
)

object Apps {
    /** 所有可启动的应用（电视应用优先，并取它们的横幅图），不含调用者自己 */
    /** 只要包名和名字（不加载图标、横幅，快很多）：判断"有没有应用市场"之类的场合用 */
    fun labels(ctx: Context): List<Pair<String, String>> {
        val pm = ctx.packageManager
        val out = LinkedHashMap<String, String>()
        for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            val list = try {
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(cat), 0)
            } catch (_: Exception) {
                emptyList()
            }
            for (ri in list) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (!out.containsKey(pkg)) out[pkg] = ri.loadLabel(pm)?.toString() ?: pkg
            }
        }
        return out.toList()
    }

    /**
     * 尽量取应用横幅的高清版本。系统默认按电视的屏幕密度给（多数是 320×180），
     * 桌面上的卡片比这大，放大后发虚；很多应用同时带了更高清的横幅，直接取那一份
     */
    private fun sharpBanner(pm: android.content.pm.PackageManager, ai: android.content.pm.ActivityInfo): android.graphics.drawable.Drawable? = try {
        val id = if (ai.banner != 0) ai.banner else ai.applicationInfo.banner
        if (id == 0) null
        else pm.getResourcesForApplication(ai.applicationInfo)
            .getDrawableForDensity(id, android.util.DisplayMetrics.DENSITY_XXHIGH, null)
    } catch (_: Throwable) {
        null
    }

    fun launchable(ctx: Context): List<AppEntry> {
        val pm = ctx.packageManager
        val map = LinkedHashMap<String, AppEntry>()
        for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            val list = try {
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(cat), 0)
            } catch (_: Exception) {
                emptyList()
            }
            for (ri in list) {
                val ai = ri.activityInfo ?: continue
                val pkg = ai.packageName
                if (pkg == ctx.packageName || map.containsKey(pkg)) continue
                val banner = if (cat == Intent.CATEGORY_LEANBACK_LAUNCHER) {
                    sharpBanner(pm, ai) ?: try {
                        ai.loadBanner(pm) ?: ai.applicationInfo.loadBanner(pm)
                    } catch (_: Exception) {
                        null
                    }
                } else null
                val icon = try {
                    ri.loadIcon(pm)
                } catch (_: Exception) {
                    null
                }
                val appInfo = ai.applicationInfo
                map[pkg] = AppEntry(
                    pkg, ri.loadLabel(pm)?.toString() ?: pkg, banner, icon,
                    appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    if (android.os.Build.VERSION.SDK_INT >= 26) appInfo.category else -1
                )
            }
        }
        return map.values.sortedBy { it.label }
    }

    fun launch(ctx: Context, pkg: String) {
        val pm = ctx.packageManager
        val i = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
        try {
            ctx.startActivity(i!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            Toast.makeText(ctx, "打不开这个应用", Toast.LENGTH_SHORT).show()
        }
    }

    fun openDetails(ctx: Context, pkg: String) {
        try {
            ctx.startActivity(
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$pkg"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            Toast.makeText(ctx, "这台电视不支持打开应用详情", Toast.LENGTH_SHORT).show()
        }
    }

    /** 所有注册为"桌面"的应用 */
    fun homeApps(ctx: Context): List<ComponentName> =
        ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }

    fun defaultHome(ctx: Context): String? = ctx.packageManager.resolveActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY
    )?.activityInfo?.packageName?.takeIf { it != "android" }
}
