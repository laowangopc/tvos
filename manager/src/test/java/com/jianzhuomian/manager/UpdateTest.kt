package com.jianzhuomian.manager

import com.jianzhuomian.core.Apk
import com.jianzhuomian.core.Family
import com.jianzhuomian.core.Legal
import com.jianzhuomian.core.Remote
import com.jianzhuomian.core.Update
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UpdateTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private var server: ServerSocket? = null

    @Before
    fun setUp() {
        Family.init(app)
        Family.put("update_code", "0")
    }

    @After
    fun tearDown() {
        Update.urlOverride = null
        server?.close()
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** 极简 HTTP 服务：按路径返回内容 */
    private fun serve(files: Map<String, ByteArray>): String {
        val s = ServerSocket(0)
        server = s
        thread(isDaemon = true) {
            while (!s.isClosed) try {
                s.accept().use { c ->
                    val path = c.getInputStream().bufferedReader().readLine()?.split(" ")?.getOrNull(1) ?: ""
                    val body = files[path]
                    val out = c.getOutputStream()
                    if (body == null) out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    else {
                        out.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        out.write(body)
                    }
                    out.flush()
                }
            } catch (_: Exception) {
            }
        }
        return "http://127.0.0.1:${s.localPort}"
    }

    @Test
    fun manifestParsing() {
        val good = "a".repeat(64)
        val m = Update.parse("""{"version_code": 9, "version_name": "3.0", "notes": "修了一些问题", "apps": {
            "com.jianzhuomian.launcher": {"url": "launcher.apk", "sha256": "${good.uppercase()}", "size": 10},
            "com.jianzhuomian.quiz": {"url": "https://cdn.example.com/q.apk", "sha256": "$good"},
            "com.evil.app": {"url": "evil.apk", "sha256": "$good"},
            "com.jianzhuomian.manager": {"url": "m.apk", "sha256": "not-a-hash"}
        }}""", "https://gitee.com/u/r/raw/master/apk/update.json")!!
        assertEquals(9, m.versionCode)
        assertEquals("修了一些问题", m.notes)
        // 只认我们自己的应用，且哈希格式必须对；相对地址按清单所在目录解析
        assertEquals(listOf("com.jianzhuomian.launcher", "com.jianzhuomian.quiz"), m.apps.map { it.pkg })
        assertEquals("https://gitee.com/u/r/raw/master/apk/launcher.apk", m.apps[0].url)
        assertEquals(good, m.apps[0].sha256)
        assertEquals("https://cdn.example.com/q.apk", m.apps[1].url)
        assertNull(Update.parse("not json", "https://x/update.json"))
        assertNull(Update.parse("""{"apps": {}}""", "https://x/update.json"))
    }

    @Test
    fun fetchRemembersLatestVersionAndDownloadChecksHash() {
        val apk = ByteArray(200_000) { (it % 251).toByte() }
        val base = serve(mapOf(
            "/apk/update.json" to """{"version_code": 99999, "version_name": "9.9", "apps": {
                "com.jianzhuomian.manager": {"url": "manager.apk", "sha256": "${sha(apk)}"}}}""".toByteArray(),
            "/apk/manager.apk" to apk,
        ))
        Update.urlOverride = "$base/apk/update.json"
        assertFalse(Update.available())
        val m = Update.fetch()!!
        assertTrue(Update.available())
        assertEquals("9.9", Update.latestName())

        val f = File(app.cacheDir, "t.apk")
        assertTrue(Update.download(m.apps[0], f))
        assertEquals(apk.size.toLong(), f.length())

        // 内容被换过（哈希对不上）：拒绝并删除文件
        val tampered = Update.App("com.jianzhuomian.manager", "$base/apk/manager.apk", "0".repeat(64), 0)
        assertFalse(Update.download(tampered, f))
        assertFalse(f.exists())
        // 文件不存在
        assertFalse(Update.download(Update.App("com.jianzhuomian.manager", "$base/apk/nope.apk", sha(apk), 0), f))
        // 一个随便的文件不是我们签名的 APK
        f.writeBytes(apk)
        assertFalse(Apk.sameSigner(app, f, "com.jianzhuomian.manager"))
    }

    @Test
    fun networkFeaturesWaitForConsent() {
        Legal.withdraw()
        assertFalse(Legal.accepted())
        // 没同意：即使配置了服务器也不发请求
        assertFalse(Remote.enabled)
        assertEquals(0, Remote.post("/api/tv/sync", Remote.identity(app)).status)
        Legal.accept()
        assertTrue(Legal.accepted())
        assertTrue(Legal.text(app, "privacy").contains("隐私政策"))
        assertTrue(Legal.text(app, "terms").contains("用户协议"))
        assertFalse(Legal.text(app, "privacy").contains("{operator}"))
    }
}
