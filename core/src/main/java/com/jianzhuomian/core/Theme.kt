package com.jianzhuomian.core

import android.graphics.Color

/** 一套配色。所有界面都只从当前 Palette 取色，换主题即全局生效（三个应用同步）。 */
class Palette(
    val id: String,
    val name: String,
    val bg1: Int,
    val bg2: Int,
    val card: Int,
    val cardFocus: Int,
    val accent: Int,
    val text: Int,
    val dim: Int,
    val onAccent: Int,
    val light: Boolean = false,
) {
    val good = Color.parseColor("#2FA874")
    val bad = Color.parseColor("#D9534F")

    /** 叠在壁纸上的半透明卡片色 */
    fun glass(alpha: Int = if (light) 0xE6 else 0xC8) = (card and 0x00FFFFFF) or (alpha shl 24)
}

object Themes {
    private fun c(s: String) = Color.parseColor(s)

    val all = listOf(
        Palette("midnight", "夜空蓝", c("#16263D"), c("#0B121C"), c("#1C2A3D"), c("#2C4A70"),
            c("#FFC857"), c("#EEF2F7"), c("#8DA0B8"), c("#1A1A1A")),
        Palette("graphite", "石墨黑", c("#202024"), c("#09090B"), c("#232327"), c("#3A3A42"),
            c("#F2F2F2"), c("#F5F5F7"), c("#8E8E96"), c("#111111")),
        Palette("forest", "森林绿", c("#143630"), c("#07140F"), c("#173830"), c("#22564B"),
            c("#9BE7C4"), c("#EAF5EF"), c("#8FB3A4"), c("#0B1F18")),
        Palette("aurora", "极光紫", c("#2B1C48"), c("#0D0918"), c("#271F3D"), c("#3F3166"),
            c("#C9A7FF"), c("#F1ECFA"), c("#A497BF"), c("#1A1030")),
        Palette("ocean", "深海青", c("#0E3443"), c("#06141B"), c("#12313D"), c("#1D4F62"),
            c("#6FD6E8"), c("#E8F6FA"), c("#86AAB6"), c("#04222B")),
        Palette("sand", "暖沙（浅色）", c("#F6EFE4"), c("#E4D8C4"), c("#FFFFFF"), c("#FFF1D6"),
            c("#C8762B"), c("#2A2420"), c("#7A6E63"), c("#FFFFFF"), light = true),
    )

    fun byId(id: String?) = all.firstOrNull { it.id == id } ?: all[0]
    fun current() = byId(Family.get(Family.THEME))
}
