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
    val good = Color.parseColor("#2E9E73")
    val bad = Color.parseColor("#CF5B56")

    /**
     * 焦点色：选中的按钮、选项整块变成"亮面"（深色主题是柔和的白，浅色主题是深墨色），字反色。
     * 整套界面只有这一种焦点表达；强调色只用在小面积的地方（开关、进度、数值、角标）。
     */
    val focus: Int = if (light) text else Color.parseColor("#F1F2F4")
    val onFocus: Int = if (light) Color.WHITE else Color.parseColor("#15171B")

    /** 列表里选中的行：一层更亮的玻璃，文字颜色不变 */
    val rowFocus: Int = if (light) Color.argb(0x14, 0, 0, 0) else Color.argb(0x24, 255, 255, 255)
    val rowFocusEdge: Int = if (light) Color.argb(0x30, 0, 0, 0) else Color.argb(0x4D, 255, 255, 255)

    /** 叠在壁纸上的半透明卡片色 */
    fun glass(alpha: Int = if (light) 0xE6 else 0xC8) = (card and 0x00FFFFFF) or (alpha shl 24)
}

object Themes {
    private fun c(s: String) = Color.parseColor(s)

    // 配色原则：背景压得很深、饱和度低，让内容和焦点自己发光；每套主题只有一个强调色，且不刺眼。
    val all = listOf(
        // 电视屏幕会把颜色调得很艳：深蓝在电视上会变成刺眼的宝蓝，所以默认主题只带一点点蓝
        Palette("midnight", "夜空蓝", c("#14171E"), c("#07080B"), c("#1A1D24"), c("#2C3442"),
            c("#E9C27A"), c("#F1F3F6"), c("#8791A3"), c("#1B1608")),
        Palette("graphite", "石墨黑", c("#1A1A1D"), c("#070708"), c("#1D1D20"), c("#34343A"),
            c("#E6E6EA"), c("#F4F4F6"), c("#8A8A92"), c("#111113")),
        Palette("forest", "森林绿", c("#11231F"), c("#060C0A"), c("#152620"), c("#24493F"),
            c("#9FD6BD"), c("#EDF3F0"), c("#869A92"), c("#0A1A14")),
        Palette("aurora", "极光紫", c("#1E182D"), c("#09070F"), c("#211B30"), c("#3B3158"),
            c("#C2ADEB"), c("#F2EFF8"), c("#948CA6"), c("#170F28")),
        Palette("ocean", "深海青", c("#0F232B"), c("#050B0E"), c("#13262E"), c("#1F4553"),
            c("#8CCBD8"), c("#EBF3F5"), c("#82979E"), c("#041B21")),
        Palette("sand", "暖沙（浅色）", c("#F5F0E8"), c("#E6DDCE"), c("#FFFFFF"), c("#F3E7D3"),
            c("#B0703A"), c("#27221D"), c("#7B7168"), c("#FFFFFF"), light = true),
    )

    fun byId(id: String?) = all.firstOrNull { it.id == id } ?: all[0]
    /** 当前主题。会员主题在会员到期后回到默认主题（设置不会被清掉，续费后自动恢复） */
    fun current(): Palette {
        val p = byId(Family.get(Family.THEME))
        return if (p.id in Pro.FREE_THEMES || Pro.onOrTrue()) p else all[0]
    }
}
