package com.jianzhuomian.core

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * 读题：用电视自带的「文字转语音」引擎。不联网、不花钱。
 * 不是每台电视都有中文语音引擎：没有时 [available] 为 false，界面上不显示读题按钮。
 */
object Speech {
    private var tts: TextToSpeech? = null
    @Volatile var available = false
        private set
    private var ready = false
    private var pending: String? = null
    private val waiters = ArrayList<(Boolean) -> Unit>()

    /** 初始化（可以多次调用）。done 在知道"能不能读"之后回调 */
    fun init(ctx: Context, done: ((Boolean) -> Unit)? = null) {
        if (ready) { done?.invoke(available); return }
        done?.let { waiters += it }
        if (tts != null) return
        tts = try {
            TextToSpeech(ctx.applicationContext) { status ->
                val t = tts
                available = status == TextToSpeech.SUCCESS && t != null && pickChinese(t)
                ready = true
                if (available) t?.setSpeechRate(0.9f) // 给孩子听，稍微慢一点
                pending?.let { if (available) speak(it) }
                pending = null
                val ws = waiters.toList(); waiters.clear()
                ws.forEach { it(available) }
            }
        } catch (_: Throwable) {
            ready = true; available = false
            val ws = waiters.toList(); waiters.clear()
            ws.forEach { it(false) }
            null
        }
    }

    private fun pickChinese(t: TextToSpeech): Boolean {
        for (loc in listOf(Locale.SIMPLIFIED_CHINESE, Locale.CHINA, Locale.CHINESE)) {
            val r = try { t.setLanguage(loc) } catch (_: Throwable) { TextToSpeech.LANG_NOT_SUPPORTED }
            if (r >= TextToSpeech.LANG_AVAILABLE) return true
        }
        return false
    }

    fun speak(text: String) {
        if (!ready) { pending = text; return }
        if (!available) return
        try {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "q")
        } catch (_: Throwable) {
        }
    }

    fun stop() {
        pending = null
        try { tts?.stop() } catch (_: Throwable) {}
    }

    // ---------------------------------------------------------------- 把题目变成适合读出来的话

    private val SHAPES = mapOf('●' to "圆点", '▲' to "三角形", '■' to "方块", '★' to "星星")

    /** 带声调的拼音、ü、声调符号，或者一两个字母（声母、韵母）：中文语音引擎读不准 */
    private val PINYIN = Regex("""[āáǎàōóǒòēéěèīíǐìūúǔùǖǘǚǜüˉˊˇˋ]|^[a-z]{1,2}$""")

    /**
     * 题目和选项一起读：「题目。A，选项一；B，选项二……」
     * 选项是拼音或字母时（拼音题），只读题目，让孩子看屏幕选：语音引擎会把 b 读成英文字母，反而教错。
     */
    fun script(question: String, options: List<String>): String {
        // 题目里括号注的拼音不读：「“马”（mǎ）」只读「“马”」
        val q = question.replace(Regex("""[（(][a-zāáǎàōóǒòēéěèīíǐìūúǔùǖǘǚǜü ]+[）)]"""), "")
        if (options.any { PINYIN.containsMatchIn(it.trim()) }) {
            return say(q).trimEnd('？', '?', '。') + "？看屏幕，选一选。"
        }
        val sb = StringBuilder(say(q))
        if (!sb.endsWith("。") && !sb.endsWith("？")) sb.append("。")
        options.forEachIndexed { i, o -> sb.append(" ").append("ABCD"[i]).append("，").append(say(o)).append("；") }
        return sb.toString().trimEnd('；') + "。"
    }

    /** 一段文字的读法：图形读成名字、算式读成中文；数图形的题不把个数读出来 */
    fun say(text: String): String {
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        for (line in lines) {
            val shapes = line.filter { it in SHAPES }
            val rest = line.filter { it !in SHAPES && !it.isWhitespace() }
            when {
                // 一行全是同一种图形（数一数）：只说是什么图形，个数留给孩子数
                shapes.isNotEmpty() && rest.isEmpty() && shapes.toSet().size == 1 ->
                    out += "看屏幕上的${SHAPES[shapes[0]]}"
                // 图形排成一排（找规律）：一个个读出来；末尾的问号不读（下一行会问"接下来是哪个"）
                shapes.isNotEmpty() -> out += line.split(' ', '　').filter { it.isNotBlank() && it != "？" && it != "?" }
                    .joinToString("、") { tok -> tok.map { SHAPES[it] ?: it.toString() }.joinToString("") }
                else -> out += math(line)
            }
        }
        return out.joinToString("，")
    }

    /** 算式读法：3 + 5 = ? → 3 加 5 等于几 */
    fun math(s: String): String {
        var t = s
        t = t.replace(Regex("""=\s*[?？]"""), "等于几")
        t = t.replace("=", "等于").replace("+", "加").replace("×", "乘").replace("÷", "除以")
        t = t.replace(Regex("""(?<=[\d)）\s])[-−](?=[\s\d(（])"""), "减")
        t = t.replace("（ ）", "括号").replace("( )", "括号")
        return t
    }
}
