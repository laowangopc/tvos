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
    }

    /** 同步一次（阻塞）。返回下次同步的间隔秒数 */
    fun sync(ctx: Context): Int {
        Prefs.init(ctx)
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pendingAcks = sp.getString("acks", "")!!.split(",").mapNotNull { it.toLongOrNull() }
        val body = Remote.identity(ctx).put("status", status(ctx)).put("acks", JSONArray(pendingAcks))
        Family.get(License.KEY_TOKEN)?.takeIf { it.isNotBlank() }?.let { body.put("license", it) }
        val r = Remote.post("/api/tv/sync", body)
        val json = r.json?.takeIf { r.ok } ?: return 60 // 服务器不通：一分钟后再试
        // 刚付款或续费：服务器把新证书顺路带回来（会员页没开着也能生效）
        json.optString("license").takeIf { it.isNotEmpty() }?.let { License.accept(ctx, it) }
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
            "lock_now" -> Prefs.lockNow()
            else -> return false
        }
        return true
    }
}
