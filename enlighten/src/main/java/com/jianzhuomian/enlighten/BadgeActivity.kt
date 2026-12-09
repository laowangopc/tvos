package com.jianzhuomian.enlighten

import android.app.Activity
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.jianzhuomian.core.*

/**
 * 我的奖章：16 枚奖章（拿到的亮着，没拿到的灰色、写着还差多少），右上角是心愿卡。
 * 心愿由家长输入密码后设置：选一个心愿、定要攒多少颗星；攒够了孩子去找家长兑换。
 */
class BadgeActivity : TvActivity() {
    private lateinit var root: FrameLayout
    private lateinit var info: TextView
    private var stats: Rewards.Stats? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this).apply { setBackgroundColor(K.BG) }
        setContentView(root)
        load()
    }

    private fun load() {
        Learning.io.execute {
            val quiz = Peers.quizStatus()?.totalCorrect ?: 0
            val s = Rewards.stats(this, quiz)
            Rewards.check(this, s)
            runOnUiThread { if (!isFinishing) { stats = s; render(s) } }
        }
    }

    private fun render(s: Rewards.Stats) {
        root.removeAllViews()
        val earned = Rewards.earned(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(48), dp(28), dp(48), dp(20)) }

        // 上面一行：标题 + 心愿卡
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        title.addView(text("我的奖章", 38f, K.INK, bold = true))
        title.addView(text("已经得到 ${earned.size} / ${Rewards.BADGES.size} 枚  ·  一共 ${s.stars} 颗星", 18f, K.SUB))
        top.addView(title, lp(0, WRAP, 1f))
        top.addView(wishCard(s), lp(dp(400), WRAP))
        col.addView(top, lp(ViewGroup.LayoutParams.MATCH_PARENT, WRAP))

        // 奖章：两行，每行 8 枚
        val cells = ArrayList<View>()
        for (row in Rewards.BADGES.chunked(8)) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false }
            for (b in row) {
                val got = b.id in earned
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    isFocusable = true; background = kidCard(20); setPadding(dp(6), dp(8), dp(6), dp(6))
                    contentDescription = b.name
                }
                cell.addView(ImageView(this).apply {
                    setImageResource(b.img)
                    if (!got) { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }); alpha = 0.4f }
                }, lp(dp(80), dp(80)))
                cell.addView(text(b.name, 15f, if (got) K.INK else K.LOCK, bold = got).apply { maxLines = 1; gravity = Gravity.CENTER })
                cell.setOnFocusChangeListener { v, has ->
                    v.animate().scaleX(if (has) 1.08f else 1f).scaleY(if (has) 1.08f else 1f).setDuration(150).start()
                    if (has) info.text = "${b.name}：${b.desc}" + if (got) "  ·  已经得到啦！" else "  ·  ${Rewards.remaining(b, s)}"
                }
                cell.setOnClickListener { if (got) Voice.say(Rewards.badgeSay(b)) }
                cells += cell
                r.addView(cell, lp(dp(98), WRAP).apply { setMargins(dp(3), dp(6), dp(3), dp(6)) })
            }
            col.addView(r, lp(ViewGroup.LayoutParams.MATCH_PARENT, WRAP).apply { topMargin = dp(10) })
        }
        info = text("", 20f, K.INK).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0) }
        col.addView(info, lp(ViewGroup.LayoutParams.MATCH_PARENT, WRAP))
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        cells.firstOrNull()?.requestFocus()
    }

    /** 心愿卡：心愿、进度条、家长按钮（设置 / 兑换） */
    private fun wishCard(s: Rewards.Stats): View {
        val w = Rewards.wish(this)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(0xFFFFFFFF.toInt(), 22, K.LINE, 2)
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        if (w == null) {
            card.addView(text("心愿卡", 20f, K.INK, bold = true))
            card.addView(text("请爸爸妈妈定一个心愿，攒星星来换", 16f, K.SUB))
        } else {
            val got = w.got(s.stars)
            card.addView(text("心愿：${w.text}", 20f, K.INK, bold = true).apply { maxLines = 1 })
            card.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = w.goal; progress = got
                progressTintList = android.content.res.ColorStateList.valueOf(K.STAR)
            }, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(14)).apply { topMargin = dp(6) })
            card.addView(text(if (w.done(s.stars)) "★ $got / ${w.goal}  心愿达成啦！找爸爸妈妈兑换吧" else "★ $got / ${w.goal}  再攒 ${w.goal - got} 颗星就能换",
                16f, if (w.done(s.stars)) K.GOOD else K.SUB))
        }
        val btn = text(if (w != null && w.done(s.stars)) "已兑换（家长）" else "设置心愿（家长）", 15f, K.FOCUS, bold = true).apply {
            isFocusable = true; background = kidCard(14); setPadding(dp(12), dp(4), dp(12), dp(4))
            setOnClickListener { editWish(w != null && w.done(s.stars)) }
        }
        card.addView(btn, lp(WRAP, WRAP).apply { topMargin = dp(6) })
        return card
    }

    private fun editWish(redeem: Boolean) {
        val s = stats ?: return
        Pin.verify(this) {
            if (redeem) {
                Rewards.clearWish(this); render(s); return@verify
            }
            val items = Rewards.WISH_PRESETS + if (Rewards.wish(this) != null) listOf("不要心愿了") else emptyList()
            Ui.choose(this, "选一个心愿", items) { i ->
                if (i >= Rewards.WISH_PRESETS.size) { Rewards.clearWish(this); render(s); return@choose }
                Ui.choose(this, "要攒多少颗星？", Rewards.WISH_GOALS.map { "$it 颗星" }) { g ->
                    Rewards.setWish(this, Rewards.WISH_PRESETS[i], Rewards.WISH_GOALS[g], s.stars)
                    render(s)
                }
            }
        }
    }
}

/** 拿到新奖章、心愿达成：全屏庆祝，一枚一枚弹出来 */
object Celebrate {
    fun show(act: Activity, badges: List<Rewards.Badge>, wishDone: Rewards.Wish?, then: () -> Unit = {}) {
        val content = act.findViewById<FrameLayout>(android.R.id.content) ?: return then()
        val queue = ArrayDeque(badges)
        fun next() {
            val b = queue.removeFirstOrNull()
            if (b == null && wishDone == null) { then(); return }
            val layer = FrameLayout(act).apply { setBackgroundColor(0xCC3A2E26.toInt()); isClickable = true }
            val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
            val img = ImageView(act).apply {
                if (b != null) setImageResource(b.img) else setImageResource(R.drawable.badge_course5)
                scaleX = 0f; scaleY = 0f
            }
            col.addView(img, LinearLayout.LayoutParams(act.dp(220), act.dp(220)))
            col.addView(act.text(if (b != null) "新奖章：${b.name}" else "心愿达成：${wishDone!!.text}", 40f, 0xFFFFFFFF.toInt(), bold = true)
                .apply { setPadding(0, act.dp(16), 0, act.dp(4)); gravity = Gravity.CENTER }, LinearLayout.LayoutParams(WRAP, WRAP))
            col.addView(act.text(if (b != null) b.desc else "快去找爸爸妈妈兑换吧！", 22f, 0xFFFFE9C7.toInt()).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(WRAP, WRAP))
            val ok = act.text("太棒了 ▶", 22f, K.INK, bold = true).apply {
                isFocusable = true; background = act.kidCard(24); setPadding(act.dp(30), act.dp(10), act.dp(30), act.dp(10))
            }
            col.addView(ok, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = act.dp(24) })
            layer.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
            content.addView(layer, FrameLayout.LayoutParams(MATCH, MATCH))
            img.animate().scaleX(1f).scaleY(1f).setDuration(520).setInterpolator(Motion.spring).start()
            ok.requestFocus()
            Voice.say(if (b != null) Rewards.badgeSay(b) else Rewards.WISH_DONE)
            ok.setOnClickListener {
                content.removeView(layer)
                if (b == null) { then(); return@setOnClickListener }
                if (queue.isEmpty() && wishDone != null) {
                    // 最后再庆祝心愿达成
                    show(act, emptyList(), wishDone, then)
                } else next()
            }
        }
        next()
    }

    /** 学完一课后：记下今天学过，算一遍奖章和心愿，有新的就庆祝 */
    fun afterLesson(act: Activity, then: () -> Unit = {}) {
        Rewards.studiedToday(act)
        Learning.io.execute {
            val quiz = Peers.quizStatus()?.totalCorrect ?: 0
            val s = Rewards.stats(act, quiz)
            val new = Rewards.check(act, s)
            val wish = if (Rewards.announceWishOnce(act, s.stars)) Rewards.wish(act) else null
            act.runOnUiThread { if (!act.isFinishing && (new.isNotEmpty() || wish != null)) show(act, new, wish, then) }
        }
    }
}
