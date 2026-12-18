package com.jianzhuomian.quiz

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.jianzhuomian.core.Apps
import com.jianzhuomian.core.Device
import com.jianzhuomian.core.Family
import com.jianzhuomian.core.Peers
import com.jianzhuomian.core.License
import com.jianzhuomian.core.Remote
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 手机远程管理（电视端）：定时和服务器同步——上报今日答题状态，取回家长在手机上发的指令并执行。
 * 只上报答题相关的状态，不上报孩子在看什么。
 */
object RemoteSync {
    private const val PREFS = "remote"
    private const val MAX_UNLOCK_MIN = 24 * 60

    private val running = AtomicBoolean(false)
    @Volatile private var nextAt = 0L
    private val main = Handler(Looper.getMainLooper())

    /** 由守护服务每几秒调用一次；真正的同步间隔由服务器下发（默认 15 秒） */
    fun maybeSync(ctx: Context) {
        if (!Remote.enabled) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < nextAt || !running.compareAndSet(false, true)) return
        nextAt = now + 15_000
        val app = ctx.applicationContext
        Thread {
            try {
                val poll = sync(app)
                nextAt = android.os.SystemClock.elapsedRealtime() + poll * 1000L
            } finally {
                running.set(false)
            }
        }.start()
    }

    fun status(ctx: Context, now: Long = System.currentTimeMillis()): JSONObject {
        val free = Prefs.freeUntil(now)
        val o = JSONObject()
        // 守护是否还开着：孩子在系统设置里关掉的话，家长手机上会看到提醒。只在装了桌面时上报
        if (Peers.installed(ctx, Peers.LAUNCHER)) {
            o.put("guard_on", Device.guardAccessibilityOn(ctx))
            o.put("home_default", Apps.defaultHome(ctx) == Peers.LAUNCHER)
        }
        return o
            .put("enabled", Prefs.enabled)
            .put("locked", Prefs.isLocked(now))
            .put("paused", Prefs.isPaused(now))
            .put("parent_mode", Family.isParentMode(now))
            .put("free_left", if (free == Long.MAX_VALUE) -1 else ((free - now) / 1000).coerceAtLeast(0).toInt())
            .put("pause_left", if (Prefs.isPaused(now)) ((Prefs.pauseUntil - now) / 1000).toInt() else 0)
            .put("need", Prefs.questionsPerUnlock)
            .put("interval", Prefs.intervalMin)
            .put("today_correct", Prefs.todayCorrect)
            .put("today_wrong", Prefs.todayWrong)
            .put("grade", Prefs.grade)
            .put("bedtime_on", Prefs.bedtimeOn)
            .put("bedtime_sleep", Prefs.bedtimeSleep)
            .put("bedtime_wake", Prefs.bedtimeWake)
            .put("bedtime_now", Bedtime.current(now) == Bedtime.State.SLEEP)
    }

    private const val REPORT_EVERY_MS = 30 * 60_000L
    private const val KID_EVERY_MS = 5 * 60_000L
    @Volatile private var kidAt = 0L
    @Volatile private var kidJson: String? = null

    /** 启蒙乐园学了什么：问它要学习日记（没装就没有）。跨应用调用，最多 5 分钟问一次 */
    private fun kidReport(ctx: Context): String? {
        val now = android.os.SystemClock.elapsedRealtime()
        if (kidAt != 0L && now - kidAt < KID_EVERY_MS) return kidJson
        kidAt = now
        kidJson = if (Peers.installed(ctx, Peers.ENLIGHTEN)) runCatching { Peers.kidReport() }.getOrNull() else null
        return kidJson
    }

    /**
     * 学习报告：只在开通了会员、并且绑定了家长手机时上传；内容没变就不重复传（最多半小时补传一次）。
     * 返回要带上的报告和它的标记；不需要上传时返回 null
     */
    private fun reportToSend(ctx: Context, sp: android.content.SharedPreferences): Pair<JSONObject, String>? {
        if (sp.getInt("parents", 0) <= 0 || !License.has(ctx, Study.FEATURE)) return null
        if (!com.jianzhuomian.core.Legal.accepted(com.jianzhuomian.core.Legal.REPORT_VERSION)) return null // 家长还没同意新版隐私政策
        Study.init(ctx)
        val kid = kidReport(ctx)
        val stamp = Study.reportStamp(kid)
        val fresh = System.currentTimeMillis() - sp.getLong("report_at", 0) < REPORT_EVERY_MS
        if (stamp == sp.getString("report_stamp", null) && fresh) return null
        return Study.report(kid = kid) to stamp
    }

    /** 同步一次（阻塞）。返回下次同步的间隔秒数 */
    fun sync(ctx: Context): Int {
        Prefs.init(ctx)
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pendingAcks = sp.getString("acks", "")!!.split(",").mapNotNull { it.toLongOrNull() }
        Messages.init(ctx)
        val seenAcks = Messages.pendingAcks()
        val body = Remote.identity(ctx).put("status", status(ctx)).put("acks", JSONArray(pendingAcks))
            .put("msg_seen", JSONArray(seenAcks))
        Family.get(License.KEY_TOKEN)?.takeIf { it.isNotBlank() }?.let { body.put("license", it) }
        val report = reportToSend(ctx, sp)
        report?.let { body.put("report", it.first) }
        val r = Remote.post("/api/tv/sync", body)
        val json = r.json?.takeIf { r.ok } ?: return 60 // 服务器不通：一分钟后再试
        val ed = sp.edit().putInt("parents", json.optInt("parents"))
        if (report != null) ed.putString("report_stamp", report.second).putLong("report_at", System.currentTimeMillis())
        ed.apply()
        // 刚付款或续费：服务器把新证书顺路带回来（会员页没开着也能生效）
        json.optString("license").takeIf { it.isNotEmpty() }?.let { License.accept(ctx, it) }
        // 家人留言：孩子看过的已告诉服务器；新留言（照片先下载好）弹出来
        Messages.acked(seenAcks)
        val msgs = json.optJSONArray("messages")
        if (msgs != null && msgs.length() > 0 &&
            Messages.receive(msgs) { id -> Remote.fetch("/api/tv/msg_photo", Remote.identity(ctx).put("id", id), 600 * 1024) }) {
            main.post { if (!MessageActivity.visible) runCatching { ctx.startActivity(MessageActivity.intent(ctx)) } }
        }
        // 上面带去的确认已送达，可以清掉了
        val applied = sp.getString("applied", "")!!.split(",").mapNotNull { it.toLongOrNull() }.toMutableList()
        val newAcks = ArrayList<Long>()
        val cmds = json.optJSONArray("commands") ?: JSONArray()
        var changed = false
        for (i in 0 until cmds.length()) {
            val c = cmds.optJSONObject(i) ?: continue
            val id = c.optLong("id", -1)
            if (id < 0) continue
            newAcks += id
            if (id in applied) continue // 上次的确认没送到，服务器重发了：不重复执行
            if (apply(c.optString("type"), c.optInt("minutes"))) changed = true
            if (c.optString("type").startsWith("set_")) sp.edit().remove("report_stamp").apply() // 年级变了：报告里也要更新
            applied += id
        }
        sp.edit()
            .putString("acks", newAcks.joinToString(","))
            .putString("applied", applied.takeLast(100).joinToString(","))
            .apply()
        if (changed) main.post { QuizActivity.closeIfUnlocked() }
        // 有指令刚执行：马上再同步一次，让家长手机上尽快看到"已送达"和新状态
        return if (newAcks.isNotEmpty()) 2 else json.optInt("poll", 15).coerceIn(5, 600)
    }

    /** 执行一条家长指令。返回是否改变了状态 */
    fun apply(type: String, minutes: Int, now: Long = System.currentTimeMillis()): Boolean {
        when (type) {
            "add_time" -> {
                if (minutes !in 1..MAX_UNLOCK_MIN) return false
                // 还在自由时间里：在剩余时间上累加；否则从现在算起
                val base = if (!Prefs.isLocked(now) && Prefs.unlockedUntil > now) Prefs.unlockedUntil else now
                Prefs.unlockedUntil = minOf(base + minutes * 60_000L, now + MAX_UNLOCK_MIN * 60_000L)
            }
            "pause" -> {
                if (minutes !in 1..MAX_UNLOCK_MIN) return false
                Prefs.pauseUntil = now + minutes * 60_000L
            }
            "pause_today" -> {
                val midnight = Calendar.getInstance().apply {
                    timeInMillis = now
                    add(Calendar.DAY_OF_YEAR, 1)
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                Prefs.pauseUntil = midnight
            }
            "resume" -> Prefs.pauseUntil = 0L
            // 家长在手机上改答题设置（参数借用 minutes 字段）
            "set_grade" -> {
                if (minutes !in GRADE_MIN..GRADE_MAX) return false
                Prefs.grade = minutes
            }
            "set_interval" -> {
                if (minutes !in 5..120) return false
                Prefs.intervalMin = minutes
            }
            "set_count" -> {
                if (minutes !in 1..10) return false
                Prefs.questionsPerUnlock = minutes
            }
            "lock_now" -> Prefs.lockNow()
            // 作息提醒：minutes 是一天里的第几分钟；睡觉时间传 -1 表示关闭
            "set_bedtime" -> {
                if (minutes == -1) { Prefs.bedtimeOn = false; return true }
                if (minutes !in 0 until 24 * 60) return false
                Prefs.bedtimeSleep = minutes; Prefs.bedtimeOn = true
            }
            "set_wake" -> {
                if (minutes !in 0 until 24 * 60) return false
                Prefs.bedtimeWake = minutes
            }
            // 家长在手机上「今晚晚点睡」：临时解锁多少分钟
            "bedtime_free" -> {
                if (minutes !in 1..180) return false
                Prefs.bedtimeFreeUntil = now + minutes * 60_000L
            }
            else -> return false
        }
        return true
    }
}
