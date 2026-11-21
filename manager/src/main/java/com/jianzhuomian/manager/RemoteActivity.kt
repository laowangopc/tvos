package com.jianzhuomian.manager

import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import android.widget.Toast
import com.jianzhuomian.core.*
import java.util.concurrent.Executors

/**
 * 手机远程管理：显示绑定二维码。家长用微信扫码后，就能在手机上加时、暂停答题、查看今日答题。
 * 二维码 10 分钟有效、只能扫一次；扫过或快过期时自动换新的。
 */
class RemoteActivity : TvActivity() {

    companion object {
        private const val POLL_MS = 3_000L
        private const val REFRESH_BEFORE_MS = 60_000L
    }

    private lateinit var ui: SettingsList
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var resumed = false

    private var code: String? = null
    private var qr: Bitmap? = null
    private var expiresAt = 0L
    private var parents = -1
    private var error: String? = null

    private val poll = object : Runnable {
        override fun run() {
            if (!resumed) return
            val c = code
            if (c == null || System.currentTimeMillis() > expiresAt - REFRESH_BEFORE_MS) newCode()
            else io.execute {
                val r = Remote.pairStatus(this@RemoteActivity, c)
                handler.post {
                    if (!resumed || !r.ok) return@post
                    val n = r.json!!.optInt("parents")
                    if (r.json!!.optBoolean("bound")) {
                        Toast.makeText(this@RemoteActivity, "绑定成功！现在可以用手机管理这台电视了", Toast.LENGTH_LONG).show()
                        parents = n
                        newCode() // 这个二维码用掉了：换一个，方便另一位家长接着扫
                    } else if (n != parents) {
                        parents = n; ui.render()
                    }
                }
            }
            handler.postDelayed(this, POLL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = SettingsList(this, "手机远程管理", "用微信扫码绑定\n不在家也能管电视\n\n返回键退出", R.drawable.hero_remote) { build() }
        setContentView(ui.view)
        ui.render()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (!Family.isParentMode()) {
            Pin.verify(this, onCancel = { finish() }) { Family.enterParentMode(); ui.render() }
        }
        handler.removeCallbacks(poll)
        handler.post(poll)
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(poll)
        super.onPause()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    private fun newCode() {
        code = null
        io.execute {
            val r = Remote.pair(this)
            val url = r.json?.optString("url").orEmpty()
            val bmp = if (r.ok && url.isNotEmpty()) Qr.bitmap(url, dp(200)) else null
            handler.post {
                if (isFinishing) return@post
                if (bmp != null) {
                    code = r.json!!.optString("code")
                    qr = bmp
                    expiresAt = System.currentTimeMillis() + r.json!!.optInt("expires_in", 600) * 1000L
                    parents = r.json!!.optInt("parents")
                    error = null
                } else {
                    qr = null
                    error = r.message ?: "连不上服务器，稍后会自动重试。可以在「电视管家 → 设备检测 → 网络诊断」里查看原因。"
                    expiresAt = 0L
                }
                ui.render()
            }
        }
    }

    private fun SettingsList.build() {
        val act = this@RemoteActivity

        header("绑定手机")
        val bmp = qr
        if (bmp != null) {
            custom(ImageView(act).apply { setImageBitmap(bmp); contentDescription = "绑定二维码" }, act.dp(200), act.dp(200))
            info("用微信扫一扫。绑定后把手机上的页面收藏起来，或转发给家人一起管理。\n二维码 10 分钟内有效，只能扫一次，扫完会自动换新的。")
        } else {
            info(error ?: "正在获取二维码…")
        }

        header("已绑定")
        action("parents", "已绑定的手机", if (parents < 0) "…" else "$parents 部") {}
        if (parents > 0) action("unbind", "解除所有手机的绑定", "▶", sub = "手机上的页面会立即失效，需要重新扫码") {
            Ui.confirm(act, "解除所有手机的绑定？", "之后任何手机都不能再管理这台电视，需要重新扫码绑定。", "解除") {
                io.execute {
                    val r = Remote.unbindAll(act)
                    handler.post {
                        if (r.ok) { parents = 0; Toast.makeText(act, "已解除", Toast.LENGTH_SHORT).show(); newCode() }
                        else Toast.makeText(act, r.message ?: "连不上服务器，请稍后再试", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        header("说明")
        info("手机上可以：加时、让孩子现在答题、暂停答题、查看今日答对答错。")
        if (License.enabled && !License.isMember(act))
            info("查看状态免费；远程操作、改答题设置、学习报告和错题本需要开通家长会员（电视管家 → 家长会员）。")
        info("只上传答题相关的状态，不会上传孩子在看什么。")
    }
}
