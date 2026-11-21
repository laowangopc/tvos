package com.jianzhuomian.quiz

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.graphics.Typeface
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.jianzhuomian.core.*
import kotlin.random.Random

/**
 * 动一动：猫头鹰带着做 4 个动作，每个 15 秒，屏幕上倒计时。
 * 孩子不能跳过；家长按返回键输入密码可以跳过。
 */
class MoveActivity : TvActivity() {
    companion object {
        @Volatile var visible = false
        private const val INTRO_MS = 3500L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private val moves = Move.pick(Random(System.currentTimeMillis()))
    private var index = -1

    private lateinit var owl: ImageView
    private lateinit var step: TextView
    private lateinit var name: TextView
    private lateinit var hint: TextView
    private lateinit var ring: RingView
    private lateinit var seconds: TextView
    private lateinit var ringBox: FrameLayout
    private lateinit var doneBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        val root = FrameLayout(this)
        root.addView(flowBackdrop(), FrameLayout.LayoutParams(MATCH, MATCH))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        owl = ImageView(this).apply {
            setImageResource(R.drawable.move_clap)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        ObjectAnimator.ofFloat(owl, "translationY", 0f, -dpf(14f)).apply {
            duration = 900; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }.start()
        row.addView(owl, lp(dp(320), dp(320)).apply { rightMargin = dp(64) })

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        step = text("动一动", 20f, P.dim)
        col.addView(step)
        name = text("", 56f, P.text).apply { typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) }
        col.addView(name)
        hint = text("", 22f, P.dim).apply { setLineSpacing(0f, 1.3f); setPadding(0, dp(8), 0, dp(24)) }
        col.addView(hint, lp(dp(460), WRAP))
        ringBox = FrameLayout(this)
        ring = RingView(this, 7f).apply { color = P.accent; trackColor = Art.withAlpha(P.text, 0x22) }
        ringBox.addView(ring, FrameLayout.LayoutParams(dp(120), dp(120)))
        seconds = text("", 40f, P.text).apply { gravity = Gravity.CENTER }
        ringBox.addView(seconds, FrameLayout.LayoutParams(dp(120), dp(120)))
        col.addView(ringBox, lp(dp(120), dp(120)))
        doneBtn = tvButton("继续看电视", 22f) { finishMove() }.apply {
            setPadding(dp(48), dp(14), dp(48), dp(14)); visibility = View.GONE
        }
        col.addView(doneBtn, lp(WRAP, WRAP))
        row.addView(col, lp(WRAP, WRAP))
        root.addView(row, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(text("家长可以按返回键跳过", 15f, P.dim).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply { bottomMargin = dp(28) })
        setContentView(root)
        intro()
    }

    private fun intro() {
        val min = Prefs.moveEvery.takeIf { it > 0 } ?: 30
        name.text = "起来动一动"
        hint.text = Move.intro(min)
        ringBox.visibility = View.INVISIBLE
        say(Move.intro(min))
        handler.postDelayed({ next() }, INTRO_MS)
    }

    private fun next() {
        index++
        if (index >= moves.size) { done(); return }
        val m = moves[index]
        owl.setImageResource(m.img)
        Motion.enter(owl, 0, 20f)
        step.text = "第 ${index + 1} / ${moves.size} 个"
        name.text = m.name
        hint.text = m.say
        ringBox.visibility = View.VISIBLE
        ring.progress = 0f
        ring.animateTo(1f, Move.SECONDS * 1000L)
        say(m.say)
        for (s in 0 until Move.SECONDS) handler.postDelayed({ seconds.text = (Move.SECONDS - s).toString() }, s * 1000L)
        handler.postDelayed({ next() }, Move.SECONDS * 1000L)
    }

    private fun done() {
        owl.setImageResource(R.drawable.move_clap)
        step.text = "动一动"
        name.text = "休息好啦！"
        hint.text = "眼睛和身体都休息过了，继续看电视吧"
        ringBox.visibility = View.GONE
        doneBtn.visibility = View.VISIBLE
        doneBtn.requestFocus()
        say(Move.DONE)
        handler.postDelayed({ finishMove() }, 6000)
    }

    private fun finishMove() {
        Move.reset(SystemClock.elapsedRealtime())
        if (!isFinishing) finish()
    }

    /** 有录音就放录音，没有用电视朗读 */
    private fun say(text: String) {
        stopVoice()
        val afd = try { assets.openFd(Move.audioFile(text)) } catch (_: Exception) { null }
        if (afd == null) { Speech.speak(text); return }
        try {
            player = MediaPlayer().apply {
                afd.use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                setOnCompletionListener { it.release(); if (player === it) player = null }
                prepare(); start()
            }
        } catch (_: Exception) {
            player?.release(); player = null
            Speech.speak(text)
        }
    }

    private fun stopVoice() {
        Speech.stop()
        player?.let { try { it.stop() } catch (_: Exception) {}; it.release() }
        player = null
    }

    override fun onResume() { super.onResume(); visible = true }

    override fun onPause() { visible = false; super.onPause() }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopVoice()
        super.onDestroy()
    }

    /** 孩子不能跳过；家长输入密码可以跳过 */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (doneBtn.visibility == View.VISIBLE) { finishMove(); return }
        Pin.verify(this) { finishMove() }
    }

    /** 仅供测试：直接到第 i 个动作（-1 开场，moves.size 做完） */
    internal fun jumpTo(i: Int) {
        handler.removeCallbacksAndMessages(null)
        index = i - 1
        if (i < 0) intro() else next()
    }
}
