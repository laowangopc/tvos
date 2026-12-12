package com.jianzhuomian.quiz

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log

/**
 * 常驻前台服务：每 5 秒检查一次，时间到了就把答题界面弹到最前面。
 * 孩子在别的 App 里（比如视频 App）也会被打断——这需要"悬浮窗/在其他应用上层显示"权限。
 */
class GuardService : Service() {

    companion object {
        private const val TAG = "GuardService"
        private const val CHANNEL = "guard"
        private const val CHECK_MS = 5_000L
        private const val RELAUNCH_GAP_MS = 6_000L

        fun start(ctx: Context) {
            val i = Intent(ctx, GuardService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (e: Exception) {
                Log.w(TAG, "无法启动守护服务", e)
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastLaunch = 0L

    private val tick = object : Runnable {
        override fun run() {
            check()
            handler.postDelayed(this, CHECK_MS)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // 屏幕点亮后尽快检查一次
            lastLaunch = 0L
            handler.removeCallbacks(tick)
            handler.postDelayed(tick, 800)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        startForeground(1, buildNotification())
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun check() {
        QuestionSync.maybeSync(this) // 在线题库：每 12 小时检查一次更新
        com.jianzhuomian.core.License.maybeSync(this) // 会员证书：续费后自动生效
        com.jianzhuomian.core.Update.maybeCheck(this) // 每天看一次有没有新版本（只记录，不自动安装）
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) return
        RemoteSync.maybeSync(this) // 手机远程管理：屏幕亮着时才同步，关机后家长手机上显示"电视已关闭"
        val t = SystemClock.elapsedRealtime()
        Move.seen(t)
        if (maybeBedtime(t)) return
        if (!Prefs.shouldLock()) { maybeMove(t); return }
        if (QuizActivity.visible || SettingsActivity.visible || Prefs.learning()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastLaunch < RELAUNCH_GAP_MS) return
        lastLaunch = now
        try {
            startActivity(
                Intent(this, QuizActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            Log.w(TAG, "弹出答题失败（可能缺少悬浮窗权限）", e)
        }
    }

    /** 作息提醒：睡前 10 分钟提醒一次；到了睡觉时间锁住（家长模式下不管）。弹了就返回 true（这次不再弹别的） */
    private fun maybeBedtime(now: Long): Boolean {
        if (com.jianzhuomian.core.Family.isParentMode()) return false
        val s = Bedtime.current()
        if (s == Bedtime.State.AWAKE) return false
        if (BedtimeActivity.visible) return true
        if (s == Bedtime.State.WARN) {
            val key = Bedtime.warnKey()
            if (Prefs.bedtimeWarned == key) return false
            Prefs.bedtimeWarned = key
        }
        if (now - lastLaunch < RELAUNCH_GAP_MS) return true
        lastLaunch = now
        try {
            startActivity(BedtimeActivity.intent(this, warn = s == Bedtime.State.WARN))
        } catch (e: Exception) {
            Log.w(TAG, "弹出作息提醒失败（可能缺少悬浮窗权限）", e)
        }
        return true
    }

    /** 连续看电视够久了：弹出「动一动」（答题优先，正在上课、家长模式时不弹） */
    private fun maybeMove(now: Long) {
        if (!Move.due(now, Prefs.moveEvery) || com.jianzhuomian.core.Family.isParentMode()) return
        if (MoveActivity.visible || QuizActivity.visible || SettingsActivity.visible || Prefs.learning()) return
        if (now - lastLaunch < RELAUNCH_GAP_MS) return
        lastLaunch = now
        try {
            startActivity(Intent(this, MoveActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.w(TAG, "弹出动一动失败（可能缺少悬浮窗权限）", e)
        }
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(): Notification {
        val b = if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "答题守护", NotificationManager.IMPORTANCE_MIN)
            )
            Notification.Builder(this, CHANNEL)
        } else {
            Notification.Builder(this).setPriority(Notification.PRIORITY_MIN)
        }
        return b.setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("答题桌面运行中")
            .setOngoing(true)
            .build()
    }
}
