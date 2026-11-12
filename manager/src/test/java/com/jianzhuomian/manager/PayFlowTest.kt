package com.jianzhuomian.manager

import com.jianzhuomian.core.Family
import com.jianzhuomian.core.License
import com.jianzhuomian.core.Remote
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** 付款联调：电视端（Kotlin）→ 我们的服务 → 模拟的汇付收银台 → 异步通知 → 签发证书 → 电视验证通过 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PayFlowTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private var server: Process? = null

    @Before
    fun setUp() {
        Family.init(app)
        Family.put(License.KEY_TOKEN, "")
    }

    @After
    fun tearDown() {
        Remote.baseOverride = null
        License.keyOverride = null
        server?.destroy()
    }

    @Test
    fun trialThenActivationCode() {
        val demo = DemoServer.start()
        assumeTrue("没有 python3 / cryptography，跳过联调", demo != null)
        server = demo!!.process

        // 免费试用：每台电视一次
        assertEquals(7, Remote.plans(app).json!!.getInt("trial_days"))
        val t = Remote.trial(app)
        assertTrue(t.ok && License.accept(app, t.json!!.getString("license")))
        assertTrue(License.has(app, License.Feature.REMOTE))
        val trialEnd = (License.check(app) as License.Check.Valid).info.expiresAt
        assertEquals(409, Remote.trial(app).status)
        assertEquals(0, Remote.plans(app).json!!.getInt("trial_days"))

        // 激活码：后台生成 → 电视上输入 → 在试用到期日后面累加
        val code = demo.adminCodes(1, 365)[0]
        val r = Remote.redeem(app, code.lowercase())
        assertTrue(r.ok && License.accept(app, r.json!!.getString("license")))
        val end = (License.check(app) as License.Check.Valid).info.expiresAt
        assertEquals(365.0, (end - trialEnd) / 86400_000.0, 0.01)
        val again = Remote.redeem(app, code)
        assertEquals(404, again.status)
        assertTrue(again.message!!.contains("用过"))
    }

    @Test
    fun payThenMembershipIsActive() {
        val demo = DemoServer.start()
        assumeTrue("没有 python3 / cryptography，跳过联调", demo != null)
        server = demo!!.process
        assertFalse(License.has(app, License.Feature.REMOTE))

        val plans = Remote.plans(app)
        assertTrue(plans.ok && plans.json!!.getBoolean("pay"))
        assertEquals("year", plans.json!!.getJSONArray("plans").getJSONObject(1).getString("id"))

        val order = Remote.order(app, "year")
        assertTrue(order.ok)
        assertTrue(order.json!!.getString("code_url").startsWith("https://api.huifu.com/hostingh5/"))
        val id = order.json!!.getString("order")
        assertFalse(Remote.orderStatus(app, id).json!!.getBoolean("paid"))

        demo.pay(id) // 家长扫码付款

        val st = Remote.orderStatus(app, id)
        assertTrue(st.json!!.getBoolean("paid"))
        assertTrue(License.accept(app, st.json!!.getString("license")))
        val c = License.check(app)
        assertTrue(c is License.Check.Valid)
        assertTrue(License.has(app, License.Feature.REMOTE))
        val days = ((c as License.Check.Valid).info.expiresAt - System.currentTimeMillis()) / 86400_000.0
        assertTrue(days > 364.9 && days <= 365.0)

        assertEquals("¥10", Remote.yuan(1000))
        assertEquals("¥9.9", Remote.yuan(990))
        assertEquals("¥0.01", Remote.yuan(1))
    }
}

/** 启动 server/fake_huifu.py（模拟汇付 + 我们的服务） */
class DemoServer(val process: Process, private val gateway: String) {
    fun pay(order: String) {
        val c = URL("$gateway/_pay/$order").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        check(c.responseCode == 200) { "模拟付款失败" }
    }

    fun adminCodes(count: Int, days: Int): List<String> {
        val c = URL("${Remote.baseOverride}/api/admin/codes").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Authorization", "Bearer demo-admin-token-not-for-production")
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write("""{"count":$count,"days":$days}""".toByteArray()) }
        val arr = org.json.JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("codes")
        return (0 until arr.length()).map { arr.getString(it) }
    }

    companion object {
        fun start(): DemoServer? {
            val script = listOf(File("../server/fake_huifu.py"), File("server/fake_huifu.py")).firstOrNull { it.exists() } ?: return null
            val p = try {
                ProcessBuilder("python3", script.path).redirectErrorStream(true).apply { environment()["PORT"] = "0" }.start()
            } catch (_: Exception) {
                return null
            }
            val line = p.inputStream.bufferedReader().readLine() ?: ""
            val m = Regex("""demo on :(\d+) gateway :(\d+) key=(\S+)""").find(line)
            if (m == null) {
                p.destroy(); return null
            }
            Remote.baseOverride = "http://127.0.0.1:${m.groupValues[1]}"
            License.keyOverride = License.publicKey(m.groupValues[3])
            return DemoServer(p, "http://127.0.0.1:${m.groupValues[2]}")
        }
    }
}
