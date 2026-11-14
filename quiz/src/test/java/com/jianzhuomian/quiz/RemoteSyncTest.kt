package com.jianzhuomian.quiz

import com.jianzhuomian.core.Family
import com.jianzhuomian.core.Remote
import org.json.JSONObject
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

/** 电视端（Kotlin）和真实的服务端（server/app.py）联调：绑定 → 家长发指令 → 电视执行 → 家长看到已送达 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RemoteSyncTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private var server: Process? = null
    private lateinit var base: String

    @Before
    fun setUp() {
        Prefs.init(app)
        Family.init(app)
        Family.enterKidMode()
        Prefs.enabled = true
        Prefs.lockNow()
        app.getSharedPreferences("remote", 0).edit().clear().commit()
    }

    @After
    fun tearDown() {
        Remote.baseOverride = null
        server?.destroy()
    }

    private fun startServer() {
        val script = listOf(File("../server/app.py"), File("server/app.py")).firstOrNull { it.exists() }
        assumeTrue("找不到 server/app.py", script != null)
        val db = File.createTempFile("tvos", ".db").apply { delete(); deleteOnExit() }
        val p = try {
            ProcessBuilder("python3", script!!.path).redirectErrorStream(true).apply {
                environment()["PORT"] = "0"
                environment()["TVOS_DB"] = db.path
                environment()["PUBLIC_URL"] = "https://tv.example.com"
                environment().remove("LICENSE_PUBLIC_KEY")
            }.start()
        } catch (e: Exception) {
            assumeTrue("这台机器没有 python3，跳过联调", false); return
        }
        server = p
        val line = p.inputStream.bufferedReader().readLine() ?: ""
        val port = Regex("""on :(\d+)""").find(line)?.groupValues?.get(1)
        assumeTrue("服务没有启动：$line", port != null)
        base = "http://127.0.0.1:$port"
        Remote.baseOverride = base
    }

    private fun http(method: String, path: String, body: String? = null): Pair<Int, HttpURLConnection> {
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.instanceFollowRedirects = false
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        return c.responseCode to c
    }

    private fun parentStatus(token: String) =
        JSONObject(http("GET", "/api/p/$token/status").second.inputStream.bufferedReader().readText())

    @Test
    fun parentAddsTimeFromPhone() {
        startServer()
        assertTrue(Prefs.isLocked())
        RemoteSync.sync(app) // 电视第一次连上服务器

        // 电视上显示二维码，家长扫码
        val pair = Remote.pair(app)
        assertTrue(pair.ok)
        assertTrue(pair.json!!.getString("url").startsWith("https://tv.example.com/b/"))
        val (code, conn) = http("GET", "/b/" + pair.json!!.getString("code"))
        assertEquals(303, code)
        val token = conn.getHeaderField("Location").substringAfter("/p/").substringBefore("?")
        assertTrue(Remote.pairStatus(app, pair.json!!.getString("code")).json!!.getBoolean("bound"))

        // 家长在手机上看到：孩子正在答题
        var st = parentStatus(token)
        assertTrue(st.getBoolean("online"))
        assertTrue(st.getJSONObject("status").getBoolean("locked"))

        // 家长点"加时 30 分钟" → 电视下次同步时执行
        assertEquals(200, http("POST", "/api/p/$token/cmd", """{"type":"add_time","minutes":30}""").first)
        assertEquals(2, RemoteSync.sync(app)) // 有指令：2 秒后再同步一次
        assertFalse(Prefs.isLocked())
        val left = Prefs.unlockedUntil - System.currentTimeMillis()
        assertTrue(left in 29 * 60_000L..30 * 60_000L)

        // 再同步：确认送达，并且同一条指令不会执行第二次
        RemoteSync.sync(app)
        assertTrue(Prefs.unlockedUntil - System.currentTimeMillis() <= 30 * 60_000L)
        st = parentStatus(token)
        assertEquals("done", st.getJSONArray("commands").getJSONObject(0).getString("state"))
        assertFalse(st.getJSONObject("status").getBoolean("locked"))
        assertTrue(st.getJSONObject("status").getInt("free_left") > 28 * 60)

        // "现在答题"
        http("POST", "/api/p/$token/cmd", """{"type":"lock_now"}""")
        RemoteSync.sync(app)
        assertTrue(Prefs.isLocked())

        // 电视上解除绑定后，手机链接失效
        assertTrue(Remote.unbindAll(app).ok)
        assertEquals(404, http("GET", "/api/p/$token/status").first)
    }

    @Test
    fun commandsChangeStateAsExpected() {
        val now = System.currentTimeMillis()
        assertTrue(RemoteSync.apply("add_time", 15, now))
        assertEquals(now + 15 * 60_000L, Prefs.unlockedUntil)
        RemoteSync.apply("add_time", 30, now) // 还有剩余时间：累加
        assertEquals(now + 45 * 60_000L, Prefs.unlockedUntil)
        RemoteSync.apply("add_time", 240, now); RemoteSync.apply("add_time", 240, now)
        RemoteSync.apply("add_time", 240, now); RemoteSync.apply("add_time", 240, now)
        RemoteSync.apply("add_time", 240, now); RemoteSync.apply("add_time", 240, now)
        RemoteSync.apply("add_time", 240, now)
        assertEquals(now + 24 * 60 * 60_000L, Prefs.unlockedUntil) // 最多累到 24 小时

        RemoteSync.apply("lock_now", 0, now)
        assertTrue(Prefs.isLocked(now))
        RemoteSync.apply("pause", 120, now)
        assertTrue(Prefs.isPaused(now))
        RemoteSync.apply("resume", 0, now)
        assertTrue(Prefs.isLocked(now))
        RemoteSync.apply("pause_today", 0, now)
        assertTrue(Prefs.isPaused(now))
        assertTrue(Prefs.pauseUntil - now <= 24 * 3600_000L)

        assertFalse(RemoteSync.apply("format_disk", 0, now))
        assertFalse(RemoteSync.apply("add_time", -5, now))
        assertFalse(RemoteSync.apply("add_time", 99999, now))
    }

    @Test
    fun serverDownIsHarmless() {
        Remote.baseOverride = "http://127.0.0.1:9" // 没有服务在听
        assertEquals(60, RemoteSync.sync(app))
        assertTrue(Prefs.isLocked())
    }
}
