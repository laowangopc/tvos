package com.jianzhuomian.quiz

import java.security.MessageDigest
import kotlin.random.Random

/**
 * 动一动：孩子连续看电视一段时间后，猫头鹰带着做 1 分钟伸展、看远处，保护眼睛和身体。
 * 计时在 [GuardService] 里：屏幕亮着才算；关屏超过 5 分钟（或刚开机）重新计时。
 */
object Move {
    class Exercise(val img: Int, val name: String, val say: String)

    /** 护眼的两个：每次做一个，放在最后（动完了静下来） */
    val EYES = listOf(
        Exercise(R.drawable.move_far, "看远处", "看看窗外最远的地方，让眼睛休息一下"),
        Exercise(R.drawable.move_blink, "眨眨眼", "慢慢地眨眨眼睛，一下，两下，三下"),
    )
    val BODY = listOf(
        Exercise(R.drawable.move_reach, "举高高", "站起来，两只手举高高，踮起脚尖够星星"),
        Exercise(R.drawable.move_neck, "歪歪头", "慢慢歪歪头，左边一下，右边一下"),
        Exercise(R.drawable.move_twist, "扭扭腰", "小手叉腰，左扭扭，右扭扭"),
        Exercise(R.drawable.move_march, "原地踏步", "原地踏步走，一二一，一二一"),
        Exercise(R.drawable.move_clap, "拍拍手", "举起小手拍一拍，拍得响响的"),
        Exercise(R.drawable.move_squat, "蹲一蹲", "两只手向前伸，慢慢蹲下，再站起来"),
    )

    /** 每个动作做多少秒：4 个动作正好 1 分钟 */
    const val SECONDS = 15
    const val COUNT = 4
    val CHOICES = listOf(0, 20, 30, 45, 60)
    const val DONE = "休息好啦，继续看电视吧！"

    fun intro(min: Int) = "看了 $min 分钟电视啦，跟猫头鹰一起动一动吧！"

    /** 3 个身体动作 + 1 个护眼动作 */
    fun pick(r: Random): List<Exercise> = BODY.shuffled(r).take(COUNT - 1) + EYES.random(r)

    /** 会说的每一句话（tools/gen_audio.py 生成录音，放在 assets/audio/） */
    fun phrases(): List<String> = CHOICES.filter { it > 0 }.map(::intro) + (EYES + BODY).map { it.say } + DONE

    fun audioFile(text: String): String {
        val h = MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
        return "audio/" + h.take(8).joinToString("") { "%02x".format(it) } + ".mp3"
    }

    // ---------------------------------------------------------------- 计时

    /** 开始连续看的时间、最后一次看到屏幕亮着的时间（elapsedRealtime） */
    @Volatile var watchSince = 0L
    @Volatile private var lastSeen = 0L
    private const val GAP_MS = 5 * 60_000L

    /** 屏幕亮着时每隔几秒调用一次 */
    fun seen(now: Long) {
        if (lastSeen == 0L || now - lastSeen > GAP_MS) watchSince = now
        lastSeen = now
    }

    fun due(now: Long, everyMin: Int): Boolean = everyMin > 0 && watchSince > 0 && now - watchSince >= everyMin * 60_000L

    /** 做完了（或家长跳过）：重新计时 */
    fun reset(now: Long) { watchSince = now }
}
