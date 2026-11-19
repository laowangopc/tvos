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

    fun init(ctx: Context) { app = ctx.applicationContext }

    fun file(text: String): String {
        val h = MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
        return "audio/" + h.take(8).joinToString("") { "%02x".format(it) } + ".mp3"
    }

    fun say(text: String) {
        stop()
        val afd = try { app.assets.openFd(file(text)) } catch (_: Exception) { null }
        if (afd == null) { Speech.speak(text); return }
        try {
            player = MediaPlayer().apply {
                afd.use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                setOnCompletionListener { it.release(); if (player === it) player = null }
                prepare()
                start()
            }
        } catch (_: Exception) {
            player?.release(); player = null
            Speech.speak(text)
        }
    }

    fun stop() {
        Speech.stop()
        player?.let { try { it.stop() } catch (_: Exception) {}; it.release() }
        player = null
    }
}
