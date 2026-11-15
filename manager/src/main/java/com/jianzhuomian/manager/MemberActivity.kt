package com.jianzhuomian.manager

import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import android.widget.Toast
import com.jianzhuomian.core.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 家长会员：会员状态、开通和续费。
 *
 * 两种开通方式，自动选择：
 *   - 在线付款（配置了服务器和汇付支付）：选套餐 → 电视显示付款二维码 → 微信或支付宝扫码付款，几秒内自动生效；
 *   - 人工开通（没有服务器时的兜底）：扫码联系我们，签发后电视自动取到证书。
 */
class MemberActivity : TvActivity() {

    companion object {
        private const val POLL_MS = 3_000L
        private const val STATIC_POLL_MS = 6_000L
        private const val STATIC_POLL_MAX_MS = 15 * 60_000L
    }

    private class Plan(val id: String, val name: String, val days: Int, val price: Int)
    private class Order(val id: String, val name: String, val amount: Int, val qr: Bitmap, val expiresAt: Long)

    private lateinit var ui: SettingsList
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var resumed = false

    private var plans: List<Plan>? = null   // null = 还不知道服务器支不支持在线付款
    private var order: Order? = null
    private var ordering = false
    private var trialDays = 0
    private var codesOk = false

    private var staticQr: Bitmap? = null
    private var staticPollStart = 0L
    private var checking = false

    private val poll = object : Runnable {
        override fun run() {
            if (!resumed) return
            val o = order
            when {
                o != null -> {
                    if (System.currentTimeMillis() > o.expiresAt) {
                        order = null; ui.render()
                    } else io.execute {
                        val r = Remote.orderStatus(this@MemberActivity, o.id)
                        handler.post { onOrderStatus(o, r) }
                    }
                    handler.postDelayed(this, POLL_MS)
                }
                // 人工开通：页面开着时定期去取证书
                plans?.isEmpty() != false && License.url(this@MemberActivity) != null &&
                    System.currentTimeMillis() - staticPollStart < STATIC_POLL_MAX_MS -> {
                    fetchStatic(silent = true)
                    handler.postDelayed(this, STATIC_POLL_MS)
                }
                else -> handler.postDelayed(this, POLL_MS)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = SettingsList(this, "家长会员", "手机扫码开通\n付款后电视自动生效\n\n返回键退出") { build() }
        setContentView(ui.view)
        ui.render()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (!Family.isParentMode()) {
            Pin.verify(this, onCancel = { finish() }) { Family.enterParentMode(); ui.render() }
        }
        if (!License.enabled) return
        staticPollStart = System.currentTimeMillis()
        if (Remote.enabled && plans == null) loadPlans() else if (plans == null) plans = emptyList()
        handler.removeCallbacks(poll)
        handler.postDelayed(poll, 1500)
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

    // ---------------------------------------------------------------- 在线付款

    private fun loadPlans() {
        io.execute {
            val r = Remote.plans(this)
            val list = ArrayList<Plan>()
            val arr = r.json?.optJSONArray("plans")
            if (r.ok && r.json!!.optBoolean("pay") && arr != null) for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                list += Plan(p.optString("id"), p.optString("name"), p.optInt("days"), p.optInt("price"))
            }
            handler.post {
                if (isFinishing) return@post
                trialDays = if (r.ok) r.json!!.optInt("trial_days") else 0
                codesOk = r.ok && r.json!!.optBoolean("codes")
                // 服务器不通或没开通支付：退回人工开通，下次进页面再试
                plans = if (r.ok) list else emptyList()
                if (!r.ok) handler.postDelayed({ plans = null }, 30_000)
                ui.render()
            }
        }
    }

    private fun buy(p: Plan) {
        if (ordering) return
        ordering = true
        ui.render("plan:${p.id}")
        io.execute {
            val r = Remote.order(this, p.id)
            val url = r.json?.optString("code_url").orEmpty()
            val bmp = if (r.ok && url.isNotEmpty()) Qr.bitmap(url, dp(200)) else null
            handler.post {
                ordering = false
                if (isFinishing) return@post
                if (bmp != null) {
                    val j = r.json!!
                    order = Order(j.optString("order"), j.optString("name", p.name), j.optInt("amount", p.price), bmp,
                        System.currentTimeMillis() + j.optInt("expires_in", 600) * 1000L)
                    ui.render("cancel")
                } else {
                    Toast.makeText(this, r.message ?: "连不上服务器。可以在「电视管家 → 设备检测 → 网络诊断」里查看原因", Toast.LENGTH_LONG).show()
                    ui.render("plan:${p.id}")
                }
            }
        }
    }

    private fun onOrderStatus(o: Order, r: Remote.Result) {
        if (isFinishing || order !== o || !r.ok) return
        val j = r.json!!
        if (j.optBoolean("paid")) {
            order = null
            val ok = License.accept(this, j.optString("license")) || License.isMember(this)
            Toast.makeText(this, if (ok) "付款成功，会员已生效，谢谢支持！" else "付款成功。证书稍后自动生效，如长时间未生效请联系客服",
                Toast.LENGTH_LONG).show()
            ui.render("state")
        } else if (j.optBoolean("expired")) {
            order = null
            ui.render()
        }
    }

    /** 试用和激活码：服务器直接返回证书 */
    private fun claim(key: String, what: String, call: () -> Remote.Result) {
        if (ordering) return
        ordering = true
        ui.render(key)
        io.execute {
            val r = call()
            handler.post {
                ordering = false
                if (isFinishing) return@post
                if (r.ok && License.accept(this, r.json!!.optString("license"))) {
                    trialDays = 0
                    Toast.makeText(this, "$what 成功，已增加 ${r.json!!.optInt("days")} 天会员", Toast.LENGTH_LONG).show()
                    ui.render("state")
                } else {
                    Toast.makeText(this, r.message ?: "连不上服务器。可以在「电视管家 → 设备检测 → 网络诊断」里查看原因", Toast.LENGTH_LONG).show()
                    ui.render(key)
                }
            }
        }
    }

    // ---------------------------------------------------------------- 人工开通（兜底）

    private fun fetchStatic(silent: Boolean) {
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
                if (got) Toast.makeText(this, "会员已生效，谢谢支持！", Toast.LENGTH_LONG).show()
                else if (!silent) Toast.makeText(this, "还没有收到开通信息，付款后一般几分钟内生效", Toast.LENGTH_LONG).show()
                if (got || !silent) ui.render("refresh")
            }
        }
    }

    // ---------------------------------------------------------------- 界面

    private fun date(ms: Long) = SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(Date(ms))

    private fun planName(p: String) = when (p) {
        "family" -> "家庭版"
        "basic" -> "基础版"
        "revoked" -> "会员已撤销"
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
            is License.Check.Valid -> if (c.info.revoked) {
                action("state", "会员已撤销", "", sub = "如有疑问请联系客服：${Legal.contact}") {}
            } else {
                val left = ((c.info.expiresAt - System.currentTimeMillis()) / 86400_000L).coerceAtLeast(0)
                action("state", "${planName(c.info.plan)} · 已开通", "到期 ${date(c.info.expiresAt)}",
                    sub = if (left <= 30) "还剩 $left 天，现在续费时间会累加" else null) {}
            }
            is License.Check.Expired -> action("state", "会员已过期", date(c.info.expiresAt), sub = "在下面续费") {}
            is License.Check.Invalid -> action("state", "证书无效", c.reason, sub = "请联系客服重新签发") {}
            License.Check.None -> action("state", "未开通", "免费版", sub = "桌面、每日一练、电视管家的基础功能永久免费") {}
        }

        if (order == null && trialDays > 0) {
            header("免费试用")
            action("trial", "免费试用 $trialDays 天", if (ordering) "…" else "领取 ▶",
                sub = "每台电视一次，不用付款，到期不会自动扣费") { claim("trial", "领取") { Remote.trial(act) } }
        }

        val member = License.isMember(act)
        val title = if (member) "续费" else "开通会员"
        val o = order
        val ps = plans
        when {
            o != null -> {
                header("扫码支付")
                custom(ImageView(act).apply { setImageBitmap(o.qr); contentDescription = "付款二维码" }, act.dp(200), act.dp(200))
                info("${o.name} · ${Remote.yuan(o.amount)}\n用微信或支付宝扫一扫，在手机上完成付款。付款后电视会自动开通，不用做别的操作。")
                action("cancel", "换一个套餐", "返回 ▶") { order = null; render() }
            }
            ps == null -> {
                header(title)
                info("正在获取套餐…")
            }
            ps.isNotEmpty() -> {
                header(title)
                for (p in ps) {
                    val perDay = if (p.days >= 60) "  约 ${Remote.yuan(p.price * 30 / p.days)}/月" else ""
                    action("plan:${p.id}", "${p.name} · ${p.days} 天", if (ordering) "…" else "${Remote.yuan(p.price)} ▶",
                        sub = "微信、支付宝扫码支付，付款后自动开通$perDay") { buy(p) }
                }
            }
            else -> {
                header(title)
                val img = ImageView(act).apply {
                    setImageBitmap(staticQr ?: Qr.bitmap(License.buyLink(act), act.dp(200)).also { staticQr = it })
                    contentDescription = "开通二维码"
                }
                custom(img, act.dp(200), act.dp(200))
                info("用微信扫一扫上面的二维码。\n本机编号：${License.pretty(code)}（客服可能会问到）")
                if (License.url(act) != null) {
                    action("refresh", "我已付款，立即检查", if (checking) "检查中…" else "▶",
                        sub = "这个页面开着时会自动检查；也可以关掉，12 小时内自动生效") { fetchStatic(silent = false) }
                } else {
                    info("这个版本没有配置证书地址，开通后请联系客服。")
                }
            }
        }

        if (order == null && codesOk) {
            header("激活码")
            action("redeem", "输入激活码", if (ordering) "…" else "▶", sub = "12 位字母和数字，大小写和横线都可以不管") {
                Ui.input(act, "输入激活码", "", "如 ABCD-EFGH-JKLM") { code ->
                    if (code.isNotBlank()) claim("redeem", "激活") { Remote.redeem(act, code) }
                }
            }
        }

        header("会员权益")
        // 只列已经做好、现在就能用的权益；没做完的功能不在这里承诺
        val mark = if (member) "✓ " else "· "
        info(mark + "错题本：孩子答错的题自动记下，之后的答题里反复出现，连续答对 2 次才算掌握；也可以在每日一练里专门练错题")
        if (Remote.configured) {
            info(mark + "学习报告：手机上看最近 7 天每天答了多少题、各科正确率、最薄弱的一科，以及每道错题孩子选了什么")
            info(mark + "手机远程管理：不在家也能给孩子加时、让孩子现在答题、暂停或恢复答题，远程改年级和答题规则")
            info(mark + "守护提醒：孩子在电视上关掉守护时，手机上会看到提醒")
        }
        info("· 桌面、每日一练、电视管家的基础功能永久免费，不需要会员")
        if (order == null) info("本机编号：${License.pretty(code)}")
    }
}
