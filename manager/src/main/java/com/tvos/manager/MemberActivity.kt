package com.tvos.manager

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.tvos.core.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 家长会员：显示会员状态、本机编号和开通二维码。
 * 家长用手机扫码付款后，我们签发证书；这个页面开着时每几秒查一次，证书一到就自动生效。
 */
class MemberActivity : TvActivity() {

    companion object {
        private const val POLL_MS = 6_000L
        private const val POLL_MAX_MS = 15 * 60_000L // 最多连续查 15 分钟，避免页面一直开着时无限请求
    }

    private lateinit var ui: SettingsList
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var pollStart = 0L
    private var checking = false
    private var qr: Bitmap? = null

    private val poll = object : Runnable {
        override fun run() {
            if (System.currentTimeMillis() - pollStart > POLL_MAX_MS) return
            fetch(silent = true)
            handler.postDelayed(this, POLL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = SettingsList(this, "家长会员", "用手机扫码开通\n付款后电视自动生效\n\n返回键退出") { build() }
        setContentView(ui.view)
        ui.render()
    }

    override fun onResume() {
        super.onResume()
        if (!Family.isParentMode()) {
            Pin.verify(this, onCancel = { finish() }) { Family.enterParentMode(); ui.render() }
        }
        if (License.enabled && License.url(this) != null) {
            pollStart = System.currentTimeMillis()
            handler.removeCallbacks(poll)
            handler.postDelayed(poll, 1500)
        }
    }

    override fun onPause() {
        handler.removeCallbacks(poll)
        super.onPause()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    private fun date(ms: Long) = SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(Date(ms))

    private fun planName(p: String) = when (p) {
        "family" -> "家庭版"
        "basic" -> "基础版"
        else -> p
    }

    private fun SettingsList.build() {
        val act = this@MemberActivity
        val code = License.deviceCode(act)

        if (!License.enabled) {
            header("会员")
            info("这是开发版，没有启用会员功能，所有功能都可以免费使用。")
            info("本机编号：${License.pretty(code)}")
            return
        }

        header("会员状态")
        val c = License.check(act)
        when (c) {
            is License.Check.Valid -> {
                val left = ((c.info.expiresAt - System.currentTimeMillis()) / 86400_000L).coerceAtLeast(0)
                action("state", "${planName(c.info.plan)} · 已开通", "到期 ${date(c.info.expiresAt)}",
                    sub = if (left <= 30) "还剩 $left 天，扫下面的二维码续费，时间会累加" else null) {}
            }
            is License.Check.Expired -> action("state", "会员已过期", date(c.info.expiresAt), sub = "扫下面的二维码续费") {}
            is License.Check.Invalid -> action("state", "证书无效", c.reason, sub = "请联系客服重新签发") {}
            License.Check.None -> action("state", "未开通", "免费版", sub = "桌面、每日一练、电视管家的基础功能永久免费") {}
        }

        header(if (c is License.Check.Valid) "续费" else "开通会员")
        val img = ImageView(act).apply {
            setImageBitmap(qr ?: qrBitmap(License.buyLink(act), act.dp(200)).also { qr = it })
            contentDescription = "开通二维码"
        }
        custom(img, act.dp(200), act.dp(200))
        info("用微信扫一扫上面的二维码。\n本机编号：${License.pretty(code)}（客服可能会问到）")
        if (License.url(act) != null) {
            action("refresh", "我已付款，立即检查", if (checking) "检查中…" else "▶",
                sub = "这个页面开着时会自动检查；也可以关掉，12 小时内自动生效") { fetch(silent = false) }
        } else {
            info("这个版本没有配置证书地址，开通后请联系客服。")
        }

        header("会员权益")
        val has = { f: String -> (c as? License.Check.Valid)?.info?.features?.contains(f) == true }
        for ((f, label) in listOf(
            License.Feature.REMOTE to "手机远程管理：加时、暂停、查看今日答题",
            License.Feature.REPORT to "学习周报：每周推送到家长微信",
            License.Feature.TEXTBOOK to "教材同步题库：按年级和教材版本出题",
            License.Feature.MULTI_CHILD to "多个孩子分别设置",
        )) {
            info((if (has(f)) "✓ " else "· ") + label + "（即将上线）")
        }
    }

    private fun fetch(silent: Boolean) {
        if (checking) return
        checking = true
        if (!silent) ui.render("refresh")
        io.execute {
            val got = try {
                License.fetch(this)
            } catch (_: Exception) {
                false
            }
            handler.post {
                checking = false
                if (isFinishing) return@post
                if (got) {
                    handler.removeCallbacks(poll)
                    Toast.makeText(this, "会员已生效，谢谢支持！", Toast.LENGTH_LONG).show()
                } else if (!silent) {
                    Toast.makeText(this, "还没有收到开通信息，付款后一般几分钟内生效", Toast.LENGTH_LONG).show()
                }
                if (got || !silent) ui.render("refresh")
            }
        }
    }

    /** 二维码：深色点 + 白底 + 留白，电视上远看也好扫 */
    private fun qrBitmap(text: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 2,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        ))
        val px = IntArray(m.width * m.height)
        for (y in 0 until m.height) for (x in 0 until m.width) {
            px[y * m.width + x] = if (m.get(x, y)) Color.rgb(0x14, 0x18, 0x22) else Color.WHITE
        }
        val raw = Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
        return Art.rounded(raw, size * 0.06f)
    }
}
