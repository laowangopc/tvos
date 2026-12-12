package com.jianzhuomian.enlighten

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.jianzhuomian.core.*
import kotlin.random.Random

/** 小游戏列表：5 个游戏，每个 3 关，写着得了几颗星 */
class GamesActivity : TvActivity() {
    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val pro = Pro.on(this)
        val root = FrameLayout(this).apply { setBackgroundColor(K.BG); clipChildren = false }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(48), dp(28), dp(48), dp(20)); clipChildren = false; clipToPadding = false
        }
        col.addView(text("🧩 思维小游戏", 38f, K.INK, bold = true))
        col.addView(text("动动脑筋：每个游戏 3 关，越往后越难。得到的星星也算进奖章和心愿卡", 18f, K.SUB))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false }
        var first: View? = null
        for (g in Games.ALL) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                background = round(0xFFFFFFFF.toInt(), 24, K.LINE, 2); setPadding(dp(10), dp(20), dp(10), dp(18))
                clipChildren = false
            }
            card.addView(text(g.icon, 60f, K.INK).apply { gravity = Gravity.CENTER })
            card.addView(text(g.name, 26f, K.INK, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(2)) })
            card.addView(text(g.desc, 15f, K.SUB).apply { gravity = Gravity.CENTER; maxLines = 1 }, lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
            for (lv in 0 until Games.LEVELS) {
                val stars = Progress.stars(this, Games.progressId(g.id, lv))
                val locked = !pro && !Games.free(lv)
                val label = "第 ${lv + 1} 关  " + if (locked) "🔒" else "★".repeat(stars) + "☆".repeat(3 - stars)
                val btn = text(label, 19f, if (locked) K.LOCK else K.INK, bold = true).apply {
                    gravity = Gravity.CENTER; isFocusable = true; background = kidCard(18); setPadding(dp(8), dp(10), dp(8), dp(10))
                    setOnFocusChangeListener { v, has -> v.animate().scaleX(if (has) 1.08f else 1f).scaleY(if (has) 1.08f else 1f).setDuration(150).start() }
                    setOnClickListener {
                        if (locked) Pro.ask(this@GamesActivity, "全部小游戏", "每个游戏的第 1 关免费。开通后可以玩全部 ${Games.ALL.size * Games.LEVELS} 关。")
                        else startActivity(GameActivity.intent(this@GamesActivity, g.id, lv))
                    }
                }
                if (first == null) first = btn
                card.addView(btn, lp(MATCH, WRAP).apply { topMargin = dp(10) })
            }
            row.addView(card, lp(dp(160), WRAP).apply { setMargins(dp(6), 0, dp(6), 0) })
        }
        col.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(36) })
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        first?.requestFocus()
    }
}

/**
 * 玩一关小游戏。上面一行：游戏名、第几关、「再听一遍」；中间是游戏；过关后显示星星和「下一关」。
 */
class GameActivity : TvActivity() {
    companion object {
        const val EXTRA_GAME = "game"
        const val EXTRA_LEVEL = "level"
        fun intent(ctx: android.content.Context, game: String, level: Int) =
            Intent(ctx, GameActivity::class.java).putExtra(EXTRA_GAME, game).putExtra(EXTRA_LEVEL, level)
        private val COLORS = Courses.COLORS
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var game: Games.Game
    private var level = 0
    private lateinit var stage: FrameLayout
    private lateinit var status: TextView
    private val rnd = Random(System.nanoTime())
    /** 迷宫要接管方向键 */
    private var maze: MazeView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        game = Games.byId(intent.getStringExtra(EXTRA_GAME) ?: "memory")
        level = intent.getIntExtra(EXTRA_LEVEL, 0).coerceIn(0, Games.LEVELS - 1)
        val root = FrameLayout(this).apply { setBackgroundColor(K.BG); clipChildren = false }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(40), dp(20), dp(40), 0) }
        top.addView(text("${game.icon} ${game.name} · 第 ${level + 1} 关", 22f, K.SUB), lp(0, WRAP, 1f))
        status = text("", 20f, K.INK, bold = true)
        top.addView(status, lp(WRAP, WRAP).apply { rightMargin = dp(20) })
        top.addView(text("再听一遍", 18f, K.INK, bold = true).apply {
            isFocusable = true; background = kidCard(20); setPadding(dp(18), dp(6), dp(18), dp(6))
            setOnClickListener { Voice.say(game.say) }
        })
        root.addView(top, FrameLayout.LayoutParams(MATCH, WRAP))
        stage = FrameLayout(this).apply { clipChildren = false }
        root.addView(stage, FrameLayout.LayoutParams(MATCH, MATCH).apply { topMargin = dp(70) })
        setContentView(root)
        start()
    }

    override fun onDestroy() { handler.removeCallbacksAndMessages(null); Voice.stop(); super.onDestroy() }

    private fun start() {
        stage.removeAllViews()
        maze = null
        status.text = ""
        when (game.id) {
            "memory" -> memory()
            "odd" -> odd()
            "maze" -> mazeGame()
            "puzzle" -> puzzle()
            else -> diff()
        }
        handler.postDelayed({ Voice.say(game.say) }, 300)
    }

    /** 过关：存星星、说话、看看有没有新奖章 */
    private fun win(stars: Int) {
        maze = null
        Progress.save(this, Games.progressId(game.id, level), stars)
        Diary.record(this, Diary.GAME, "${game.name} 第 ${level + 1} 关")
        handler.postDelayed({ showWin(stars) }, 700)
    }

    private fun showWin(stars: Int) {
        stage.removeAllViews()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        col.addView(text("★".repeat(stars) + "☆".repeat(3 - stars), 90f, K.STAR))
        col.addView(text("过关啦！", 50f, K.INK, bold = true).apply { setPadding(0, dp(6), 0, dp(24)) })
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val again = pill("再玩一次") { start() }
        btns.addView(again)
        btns.addView(pill("回到游戏") { finish() }, lp(WRAP, WRAP).apply { leftMargin = dp(20) })
        var next: View? = null
        if (level + 1 < Games.LEVELS) {
            next = pill("下一关 ▶") {
                if (!Pro.on(this) && !Games.free(level + 1)) Pro.ask(this, "全部小游戏", "每个游戏的第 1 关免费。开通后可以玩全部 ${Games.ALL.size * Games.LEVELS} 关。")
                else { level++; recreateTop(); start() }
            }
            btns.addView(next, lp(WRAP, WRAP).apply { leftMargin = dp(20) })
        }
        col.addView(btns)
        stage.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        Motion.enter(col, 0, 30f)
        (next ?: again).requestFocus()
        Voice.say(Phrases.done(stars))
        stage.postDelayed({ if (!isFinishing) Celebrate.afterLesson(this) { (next ?: again).requestFocus() } }, 1800)
    }

    private fun recreateTop() {
        startActivity(intent(this, game.id, level)); finish()
    }

    private fun pill(label: String, onClick: () -> Unit) = text(label, 22f, K.INK, bold = true).apply {
        isFocusable = true; background = kidCard(24); setPadding(dp(26), dp(12), dp(26), dp(12))
        scaleOnFocus(1.06f); setOnClickListener { onClick() }
    }

    private fun praise() = Voice.say(Phrases.PRAISE.random(rnd))

    // ---------------------------------------------------------------- 记忆翻牌

    private fun memory() {
        val pairs = Games.memoryPairs(level)
        val cols = Games.memoryCols(level)
        val imgs = Pics.bundledContent(this).shuffled(rnd).take(pairs)
        val deck = (imgs + imgs).shuffled(rnd)
        val rows = (deck.size + cols - 1) / cols
        val size = dp(if (rows <= 2) 150 else if (rows == 3) 118 else 92)
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; clipChildren = false }
        val faceUp = BooleanArray(deck.size)
        val matched = BooleanArray(deck.size)
        val cards = ArrayList<FrameLayout>()
        var open: Int? = null
        var busy = false
        var moves = 0
        status.text = "翻了 0 次"
        fun show(i: Int, up: Boolean) {
            val c = cards[i]
            c.animate().scaleX(0f).setDuration(110).withEndAction {
                (c.getChildAt(0) as ImageView).visibility = if (up) View.VISIBLE else View.INVISIBLE
                c.getChildAt(1).visibility = if (up) View.INVISIBLE else View.VISIBLE
                c.animate().scaleX(1f).setDuration(110).start()
            }.start()
            faceUp[i] = up
        }
        deck.chunked(cols).forEachIndexed { r, rowImgs ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
            rowImgs.forEachIndexed { cIdx, img ->
                val i = r * cols + cIdx
                val card = FrameLayout(this).apply { isFocusable = true; background = kidCard(20) }
                card.addView(ImageView(this).apply {
                    setImageBitmap(Pics.get(this@GameActivity, img, img, size - dp(16))); visibility = View.INVISIBLE
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                }, FrameLayout.LayoutParams(MATCH, MATCH))
                card.addView(text("?", (size / resources.displayMetrics.density) * 0.45f, 0xFFFFFFFF.toInt(), bold = true).apply {
                    gravity = Gravity.CENTER; background = round(COLORS[(i + r) % COLORS.size], 16)
                }, FrameLayout.LayoutParams(MATCH, MATCH).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
                card.setOnFocusChangeListener { v, has -> v.animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f).setDuration(120).start() }
                card.setOnClickListener {
                    if (busy || faceUp[i] || matched[i]) return@setOnClickListener
                    show(i, true)
                    val o = open
                    if (o == null) { open = i; return@setOnClickListener }
                    moves++
                    status.text = "翻了 $moves 次"
                    open = null
                    if (deck[o] == deck[i]) {
                        matched[o] = true; matched[i] = true
                        praise()
                        Motion.pulse(cards[o]); Motion.pulse(card)
                        if (matched.all { it }) win(Games.memoryStars(pairs, moves))
                    } else {
                        busy = true
                        handler.postDelayed({ show(o, false); show(i, false); busy = false }, 900)
                    }
                }
                cards += card
                row.addView(card, lp(size, size).apply { setMargins(dp(7), dp(7), dp(7), dp(7)) })
            }
            grid.addView(row)
        }
        stage.addView(grid, FrameLayout.LayoutParams(MATCH, MATCH))
        cards.first().requestFocus()
    }

    // ---------------------------------------------------------------- 找不一样

    private fun odd() {
        var round = 0
        var mistakes = 0
        val shapes = listOf(Shape.CIRCLE, Shape.SQUARE, Shape.TRIANGLE, Shape.STAR)
        fun next() {
            stage.removeAllViews()
            if (round >= Games.ODD_ROUNDS) { win(Games.mistakeStars(mistakes)); return }
            round++
            status.text = "第 $round / ${Games.ODD_ROUNDS} 题"
            val s = shapes.random(rnd); val c = COLORS.random(rnd); val n = if (level == 2) rnd.nextInt(3, 6) else 1
            // 第 1 关颜色不一样；第 2 关形状不一样；第 3 关个数不一样
            val diff = when (level) {
                0 -> Opt.Shapes(s, COLORS.filter { it != c }.random(rnd), n)
                1 -> Opt.Shapes(shapes.filter { it != s }.random(rnd), c, n)
                else -> Opt.Shapes(s, c, n + if (rnd.nextBoolean()) 1 else -1)
            }
            val opts = MutableList(4) { Opt.Shapes(s, c, n) }
            val ans = rnd.nextInt(4); opts[ans] = diff
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false }
            val views = opts.mapIndexed { i, o ->
                ShapesView(this, o.shape, o.color, o.count).apply {
                    isFocusable = true; background = kidCard(28); setPadding(dp(14), dp(14), dp(14), dp(14))
                    scaleOnFocus(1.08f)
                    setOnClickListener {
                        if (i == ans) { praise(); Motion.pulse(this); handler.postDelayed({ next() }, 900) }
                        else { mistakes++; Motion.shake(this); Voice.say(Phrases.AGAIN) }
                    }
                }.also { row.addView(it, lp(dp(190), dp(190)).apply { setMargins(dp(12), 0, dp(12), 0) }) }
            }
            stage.addView(row, FrameLayout.LayoutParams(MATCH, MATCH))
            Motion.enter(row, 0, 20f)
            views[0].requestFocus()
        }
        next()
    }

    // ---------------------------------------------------------------- 走迷宫

    private fun mazeGame() {
        val m = Games.maze(Games.mazeSize(level), rnd)
        val shortest = m.shortest()
        val v = MazeView(this, m) { steps -> praise(); win(Games.mazeStars(shortest, steps)) }
        maze = v
        status.text = "用方向键走"
        val side = (resources.displayMetrics.heightPixels - dp(110)).coerceAtMost(dp(440))
        stage.addView(v, FrameLayout.LayoutParams(side, side, Gravity.CENTER_HORIZONTAL))
        v.isFocusable = true
        v.requestFocus()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val m = maze
        if (m != null) {
            val d = when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> 1; KeyEvent.KEYCODE_DPAD_RIGHT -> 2
                KeyEvent.KEYCODE_DPAD_DOWN -> 4; KeyEvent.KEYCODE_DPAD_LEFT -> 8
                else -> 0
            }
            if (d != 0) { if (!m.move(d)) Motion.shake(m, 4f, 200); status.text = "走了 ${m.steps} 步"; return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ---------------------------------------------------------------- 拼图（交换）

    private fun puzzle() {
        val n = Games.puzzleSize(level)
        val img = Pics.bundledContent(this).random(rnd)
        val side = (resources.displayMetrics.heightPixels - dp(120)).coerceAtMost(dp(420))
        val full = Pics.get(this, img, img, side)
        val tile = side / n
        val pieces = (0 until n * n).map { k -> Bitmap.createBitmap(full, (k % n) * tile, (k / n) * tile, tile, tile) }
        val order = Games.shuffled(n, rnd)
        val min = Games.minSwaps(order)
        var swaps = 0
        var picked: Int? = null
        status.text = "换了 0 次"
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false }
        val board = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(0xFFFFFFFF.toInt(), 18); setPadding(dp(6), dp(6), dp(6), dp(6)) }
        val cells = ArrayList<ImageView>()
        fun paint() { cells.forEachIndexed { i, v -> v.setImageBitmap(pieces[order[i]]); v.alpha = if (picked == i) 0.55f else 1f } }
        for (r in 0 until n) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until n) {
                val i = r * n + c
                val v = ImageView(this).apply {
                    isFocusable = true; background = kidCard(6); setPadding(dp(2), dp(2), dp(2), dp(2))
                    setOnClickListener {
                        val p = picked
                        if (p == null) { picked = i; paint(); return@setOnClickListener }
                        picked = null
                        if (p != i) {
                            val t = order[p]; order[p] = order[i]; order[i] = t
                            swaps++; status.text = "换了 $swaps 次"
                        }
                        paint()
                        if (order.withIndex().all { (k, x) -> k == x }) { praise(); win(Games.puzzleStars(min, swaps)) }
                    }
                }
                cells += v
                line.addView(v, lp(tile, tile))
            }
            board.addView(line)
        }
        paint()
        row.addView(board)
        // 右边放一张小的原图做参考
        val ref = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        ref.addView(text("拼成这样", 18f, K.SUB))
        ref.addView(ImageView(this).apply { setImageBitmap(full); background = round(0xFFFFFFFF.toInt(), 14); setPadding(dp(6), dp(6), dp(6), dp(6)) },
            lp(dp(150), dp(150)).apply { topMargin = dp(8) })
        ref.addView(text("先选一块，再选一块，\n两块就换位置", 16f, K.SUB).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) })
        row.addView(ref, lp(WRAP, WRAP).apply { leftMargin = dp(40) })
        stage.addView(row, FrameLayout.LayoutParams(MATCH, MATCH))
        cells.first().requestFocus()
    }

    // ---------------------------------------------------------------- 找不同

    private fun diff() {
        val rows = Games.diffRows(level); val cols = Games.diffCols(level); val k = Games.diffCount(level)
        val shapes = Shape.values().toList()
        val left = List(rows * cols) { Opt.Shapes(shapes.random(rnd), COLORS.random(rnd)) }
        val changed = (0 until rows * cols).shuffled(rnd).take(k).toSet()
        val right = left.mapIndexed { i, o ->
            if (i !in changed) o
            else if (rnd.nextBoolean()) Opt.Shapes(o.shape, COLORS.filter { it != o.color }.random(rnd))
            else Opt.Shapes(shapes.filter { it != o.shape }.random(rnd), o.color)
        }
        val found = HashSet<Int>()
        var mistakes = 0
        val leftMarks = ArrayList<View>(); val rightMarks = ArrayList<View>()
        status.text = "找到 0 / $k 处"
        val cell = dp(if (rows == 3) 96 else 76)
        fun panel(items: List<Opt.Shapes>, clickable: Boolean, marks: ArrayList<View>): LinearLayout {
            val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(0xFFFFFFFF.toInt(), 22); setPadding(dp(10), dp(10), dp(10), dp(10)) }
            for (r in 0 until rows) {
                val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 0 until cols) {
                    val i = r * cols + c
                    val o = items[i]
                    val box = FrameLayout(this)
                    box.addView(ShapesView(this, o.shape, o.color, 1).apply { setPadding(dp(10), dp(10), dp(10), dp(10)) }, FrameLayout.LayoutParams(MATCH, MATCH))
                    val ring = View(this).apply { background = round(0x00000000, 40, K.GOOD, 5); visibility = View.INVISIBLE }
                    box.addView(ring, FrameLayout.LayoutParams(MATCH, MATCH))
                    marks += ring
                    if (clickable) {
                        box.isFocusable = true; box.background = kidCard(16)
                        box.setOnClickListener {
                            if (i in found) return@setOnClickListener
                            if (i in changed) {
                                found += i
                                ring.visibility = View.VISIBLE
                                leftMarks[i].visibility = View.VISIBLE // 左边同一个位置也画圈
                                praise()
                                status.text = "找到 ${found.size} / $k 处"
                                if (found.size == k) win(Games.mistakeStars(mistakes))
                            } else { mistakes++; Motion.shake(box); Voice.say(Phrases.AGAIN) }
                        }
                    }
                    line.addView(box, lp(cell, cell))
                }
                p.addView(line)
            }
            return p
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false }
        row.addView(panel(left, false, leftMarks))
        row.addView(text("➜", 40f, K.SUB).apply { setPadding(dp(20), 0, dp(20), 0) })
        val rp = panel(right, true, rightMarks)
        row.addView(rp)
        stage.addView(row, FrameLayout.LayoutParams(MATCH, MATCH))
        ((rp.getChildAt(0) as LinearLayout).getChildAt(0)).requestFocus()
    }

    /** 仅供测试：拿到迷宫 */
    internal fun mazeView() = maze
}

/** 迷宫：方向键走，碰墙走不动；小兔子走到右下角的星星就过关 */
class MazeView(ctx: android.content.Context, val m: Games.Maze, val onWin: (steps: Int) -> Unit) : View(ctx) {
    var r = 0; var c = 0
    var steps = 0
    private var done = false
    private val wall = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = K.INK; strokeCap = Paint.Cap.ROUND }
    private val trail = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FF7A45 }
    private val emoji = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val visited = HashSet<Int>().apply { add(0) }

    fun move(d: Int): Boolean {
        if (done || !m.open(r, c, d)) return false
        val (_, dr, dc) = Games.DIRS.first { it.first == d }
        r += dr; c += dc; steps++
        visited += r * m.n + c
        invalidate()
        if (r == m.n - 1 && c == m.n - 1) { done = true; onWin(steps) }
        return true
    }

    override fun onDraw(cv: Canvas) {
        val pad = width * 0.04f
        val s = (width - pad * 2) / m.n
        cv.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), pad, pad, bg)
        for (k in visited) {
            val vr = k / m.n; val vc = k % m.n
            cv.drawRect(pad + vc * s + 2, pad + vr * s + 2, pad + (vc + 1) * s - 2, pad + (vr + 1) * s - 2, trail)
        }
        wall.strokeWidth = s * 0.1f
        for (rr in 0 until m.n) for (cc in 0 until m.n) {
            val x = pad + cc * s; val y = pad + rr * s
            val w = m.walls[rr][cc]
            if (w and 1 != 0) cv.drawLine(x, y, x + s, y, wall)
            if (w and 2 != 0) cv.drawLine(x + s, y, x + s, y + s, wall)
            if (w and 4 != 0) cv.drawLine(x, y + s, x + s, y + s, wall)
            if (w and 8 != 0) cv.drawLine(x, y, x, y + s, wall)
        }
        emoji.textSize = s * 0.7f
        val off = (emoji.descent() + emoji.ascent()) / 2
        cv.drawText("⭐", pad + (m.n - 0.5f) * s, pad + (m.n - 0.5f) * s - off, emoji)
        cv.drawText("🐰", pad + (c + 0.5f) * s, pad + (r + 0.5f) * s - off, emoji)
    }
}
