package com.jianzhuomian.quiz

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import com.jianzhuomian.core.*

/**
 * 作息提醒的画面：
 * - 提醒（睡前 10 分钟）：说一声，几秒后自己关掉
 * - 睡觉时间：锁住电视，直到起床时间。可以「听个睡前故事再睡」（启蒙乐园的睡前模式），家长输入密码可以临时解锁
 */
class BedtimeActivity : TvActivity() {
    companion object {
        const val EXTRA_WARN = "warn"
        @Volatile var visible = false
        private const val NIGHT = 0xFF14172E.toInt()

        fun intent(ctx: Context, warn: Boolean) = Intent(ctx, BedtimeActivity::class.java)
            .putExtra(EXTRA_WARN, warn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var warn = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        warn = intent.getBooleanExtra(EXTRA_WARN, false)
        val root = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF232A5C.toInt(), NIGHT))
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        col.addView(text("🌙", 96f, 0xFFFFE08A.toInt()).apply { gravity = Gravity.CENTER })
        val title = if (warn) Bedtime.WARN_TEXT else "该睡觉啦"
        col.addView(text(title, 52f, 0xFFFFFFFF.toInt()).apply {
            gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-light", Typeface.NORMAL); setPadding(0, dp(8), 0, dp(6))
        })
        col.addView(text(if (warn) "先把手上的节目看完，准备刷牙洗脸吧" else "眼睛和身体都要休息了，明天 ${Bedtime.hm(Prefs.bedtimeWake)} 再见",
            22f, 0xFFC9CEF0.toInt()).apply { gravity = Gravity.CENTER })
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(36), 0, 0) }
        var first: View? = null
        if (warn) {
            first = button("知道了") { finish() }
            btns.addView(first)
            handler.postDelayed({ if (!isFinishing) finish() }, 10_000)
        } else {
            if (Peers.installed(this, Peers.ENLIGHTEN)) {
                first = button("听个睡前故事再睡") {
                    // 讲故事的这段时间不锁；故事讲完屏幕自己变黑
                    Prefs.bedtimeFreeUntil = System.currentTimeMillis() + Bedtime.STORY_GRACE_MIN * 60_000L
                    if (Peers.openBedtimeStories(this)) finish()
                }
                btns.addView(first, lp(WRAP, WRAP).apply { rightMargin = dp(20) })
            }
            val parent = button("家长解锁") {
                Pin.verify(this, skipIfParent = false) {
                    Prefs.bedtimeFreeUntil = System.currentTimeMillis() + Bedtime.PARENT_UNLOCK_MIN * 60_000L
                    Toast.makeText(this, "已解锁 ${Bedtime.PARENT_UNLOCK_MIN} 分钟", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
            btns.addView(parent)
            if (first == null) first = parent
        }
        col.addView(btns)
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        first?.requestFocus()
        Speech.speak(if (warn) Bedtime.WARN_TEXT else Bedtime.sleepText(Prefs.bedtimeWake))
    }

    private fun button(label: String, onClick: () -> Unit) = tvButton(label, 22f) { onClick() }.apply {
        setPadding(dp(36), dp(14), dp(36), dp(14))
    }

    override fun onResume() {
        super.onResume()
        visible = true
        // 家长解锁了、到起床时间了、切到家长模式了：不用再锁
        if (!warn && (Bedtime.current() != Bedtime.State.SLEEP || Family.isParentMode())) finish()
    }

    override fun onPause() { visible = false; super.onPause() }

    override fun onDestroy() { handler.removeCallbacksAndMessages(null); Speech.stop(); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (warn) finish()
        else Toast.makeText(this, "到睡觉时间啦，明天再看吧", Toast.LENGTH_SHORT).show()
    }
}
