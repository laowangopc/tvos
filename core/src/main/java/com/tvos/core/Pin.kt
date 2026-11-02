package com.tvos.core

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** 遥控器友好的 4 位数字密码框：可以按遥控器数字键，也可以用方向键点屏幕上的数字。 */
class PinDialog(
    act: Activity,
    title: String,
    onCancel: (() -> Unit)? = null,
    private val onPin: (String, PinDialog) -> Unit
) : Dialog(act) {

    private val digits = StringBuilder()
    private val dots: TextView
    private val msg: TextView

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        val c = context
        val root = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(c.dp(40), c.dp(28), c.dp(40), c.dp(28))
            background = c.round(P.card, 22)
        }
        root.addView(c.text(title, 24f, bold = true), lp(WRAP, WRAP))
        msg = c.text("可以直接按遥控器上的数字键", 15f, P.dim).apply { setPadding(0, c.dp(6), 0, 0) }
        root.addView(msg, lp(WRAP, WRAP))
        dots = c.text("", 34f, P.accent).apply { setPadding(0, c.dp(10), 0, c.dp(14)) }
        root.addView(dots, lp(WRAP, WRAP))

        val keys = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("清空", "0", "删除"))
        for (rowKeys in keys) {
            val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in rowKeys) {
                val b = c.tvButton(k, if (k.length > 1) 18f else 24f) { press(k) }
                b.background = c.focusBg(P.cardFocus and 0x00FFFFFF or (0x66 shl 24), P.accent, 14)
                row.addView(b, lp(c.dp(92), c.dp(58)).apply { setMargins(c.dp(6), c.dp(6), c.dp(6), c.dp(6)) })
            }
            root.addView(row)
        }
        setContentView(root)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        render()

        if (onCancel != null) setOnCancelListener { onCancel() }
        setOnKeyListener { _, code, ev ->
            if (ev.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (code) {
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> {
                    press((code - KeyEvent.KEYCODE_0).toString()); true
                }
                in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> {
                    press((code - KeyEvent.KEYCODE_NUMPAD_0).toString()); true
                }
                KeyEvent.KEYCODE_DEL -> {
                    press("删除"); true
                }
                else -> false
            }
        }
    }

    private fun press(k: String) {
        when (k) {
            "清空" -> digits.setLength(0)
            "删除" -> if (digits.isNotEmpty()) digits.setLength(digits.length - 1)
            else -> {
                if (digits.length >= 4) return
                digits.append(k)
                render()
                if (digits.length == 4) {
                    val p = digits.toString()
                    dots.postDelayed({ onPin(p, this) }, 150)
                }
                return
            }
        }
        render()
    }

    fun error(text: String) {
        digits.setLength(0)
        render()
        msg.text = text
        msg.setTextColor(P.bad)
    }

    private fun render() {
        dots.text = (0 until 4).joinToString("   ") { if (it < digits.length) "●" else "○" }
    }
}

object Pin {
    /** 验证家长密码；还没设置过就先引导设置。已经在家长模式时直接通过。 */
    fun verify(act: Activity, onCancel: (() -> Unit)? = null, skipIfParent: Boolean = true, onOk: () -> Unit) {
        Family.init(act)
        if (skipIfParent && Family.isParentMode()) {
            onOk(); return
        }
        if (Family.pin == null) Family.pull() // 可能刚在别的应用里设置过
        val saved = Family.pin
        if (saved == null) {
            create(act, onCancel, onOk)
            return
        }
        PinDialog(act, "请输入家长密码", onCancel) { p, d ->
            if (p == saved) {
                d.dismiss(); onOk()
            } else d.error("密码不对，请重新输入")
        }.show()
    }

    fun create(act: Activity, onCancel: (() -> Unit)? = null, onDone: () -> Unit) {
        PinDialog(act, "设置 4 位家长密码", onCancel) { first, d ->
            d.dismiss()
            PinDialog(act, "再输入一次确认", onCancel) { second, d2 ->
                if (second == first) {
                    Family.put(Family.PIN, first)
                    d2.dismiss()
                    Toast.makeText(act, "家长密码已设置，桌面、答题、管家通用", Toast.LENGTH_LONG).show()
                    onDone()
                } else d2.error("两次输入不一致，请再输一次")
            }.show()
        }.show()
    }
}
