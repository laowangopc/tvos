package com.jianzhuomian.enlighten

import android.content.Context
import android.media.MediaPlayer
import com.jianzhuomian.core.Speech
import java.security.MessageDigest

/**
 * 说一句话：有录好的音频（assets/audio/<文字的 SHA-1 前 16 位>.mp3，ElevenLabs 生成）就放录音，
 * 没有就用电视自带的朗读。录音让所有电视的声音一样好听、读音准确。
 */
object Voice {
    private lateinit var app: Context
    private var player: MediaPlayer? = null
    /** 音量 0～1（睡前模式越讲越小声） */
    @Volatile var volume = 1f

    fun init(ctx: Context) { app = ctx.applicationContext }

    fun file(text: String): String {
        val h = MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
        return "audio/" + h.take(8).joinToString("") { "%02x".format(it) } + ".mp3"
    }

    /**
     * 依次说几句（比如英语单词 + 中文意思）。onLine：开始说第几句时回调（古诗一句一句高亮）；
     * 说完最后一句回调 -1
     */
    fun sayAll(texts: List<String>, onLine: ((Int) -> Unit)? = null) {
        stop()
        queue.clear()
        queue.addAll(texts.drop(1))
        lineCallback = onLine
        lineIndex = 0
        texts.firstOrNull()?.let { onLine?.invoke(0); play(it) }
    }

    private val queue = ArrayDeque<String>()
    private var lineCallback: ((Int) -> Unit)? = null
    private var lineIndex = 0

    /** 说完一句接着说下一句；用电视朗读时整串一起读 */
    private fun next() {
        val t = queue.removeFirstOrNull()
        if (t == null) { lineCallback?.invoke(-1); lineCallback = null; return }
        lineIndex++
        lineCallback?.invoke(lineIndex)
        play(t)
    }

    fun say(text: String) = sayAll(listOf(text))

    private fun play(text: String) {
        val afd = try { app.assets.openFd(file(text)) } catch (_: Exception) { null }
        val downloaded = if (afd == null) ContentStore.file(app, file(text)) else null
        if (afd == null && downloaded == null) {
            // 没有录音：剩下的话一起交给电视朗读
            Speech.speak((listOf(text) + queue).joinToString("，")); queue.clear(); return
        }
        try {
            player = MediaPlayer().apply {
                if (afd != null) afd.use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                else setDataSource(downloaded!!.path)
                setOnCompletionListener {
                    it.release()
                    if (player === it) { player = null; next() }
                }
                prepare()
                setVolume(volume, volume)
                start()
            }
        } catch (_: Exception) {
            player?.release(); player = null
            Speech.speak(text)
        }
    }

    fun stop() {
        queue.clear()
        lineCallback = null
        Speech.stop()
        player?.let { try { it.stop() } catch (_: Exception) {}; it.release() }
        player = null
    }
}
