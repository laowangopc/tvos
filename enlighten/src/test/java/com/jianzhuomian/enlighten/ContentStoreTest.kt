package com.jianzhuomian.enlighten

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
import java.net.ServerSocket
import kotlin.concurrent.thread
import java.security.MessageDigest

/** 课程内容下载：下载、核对、断网 */
@RunWith(RobolectricTestRunner::class)
class ContentStoreTest {
    private lateinit var server: ServerSocket
    private val files = HashMap<String, ByteArray>()
    private val ctx get() = RuntimeEnvironment.getApplication()

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Before fun setUp() {
        // 极简 HTTP 服务器：每个连接读一行请求，按路径回文件
        server = ServerSocket(0)
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = try { server.accept() } catch (_: Exception) { break }
                sock.use { s ->
                    val reader = s.getInputStream().bufferedReader()
                    val path = reader.readLine()?.split(" ")?.getOrNull(1).orEmpty()
                    while (reader.readLine()?.isNotEmpty() == true) {}
                    val body = files[path]
                    val out = s.getOutputStream()
                    if (body == null) out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    else { out.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); out.write(body) }
                    out.flush()
                }
            }
        }
        ContentStore.baseOverride = "http://127.0.0.1:${server.localPort}/dist/enlighten"
        ContentStore.resetForTest()
    }

    @After fun tearDown() { server.close(); ContentStore.baseOverride = null; ContentStore.resetForTest() }

    private fun publish(entries: Map<String, ByteArray>, tamper: String? = null) {
        val list = entries.map { (path, b) ->
            val h = sha(b)
            files["/dist/enlighten/f/${h.take(20)}.${path.substringAfterLast('.')}"] = if (path == tamper) b + byteArrayOf(1) else b
            "[\"$path\",\"$h\",${b.size}]"
        }
        files["/dist/enlighten/index.json"] = """{"version":"1","courses":{"animals":[${list.joinToString(",")}]}}""".toByteArray()
    }

    @Test fun downloadsAndVerifies() {
        publish(mapOf("img/fox.webp" to "fox-image".toByteArray(), "audio/0123456789abcdef.mp3" to "audio".toByteArray()))
        assertFalse(ContentStore.ready(ctx, "animals"))
        var last = 0 to 0
        assertTrue(ContentStore.ensure(ctx, "animals") { d, t -> last = d to t })
        assertEquals(2 to 2, last)
        assertEquals("fox-image", ContentStore.file(ctx, "img/fox.webp")!!.readText())
        assertTrue(ContentStore.ready(ctx, "animals"))
        // 再来一次：不用再下载
        files.clear()
        assertTrue(ContentStore.ensure(ctx, "animals"))
    }

    @Test fun rejectsTamperedFile() {
        publish(mapOf("img/fox.webp" to "fox-image".toByteArray(), "img/deer.webp" to "deer".toByteArray()), tamper = "img/deer.webp")
        assertFalse(ContentStore.ensure(ctx, "animals"))
        assertNull(ContentStore.file(ctx, "img/deer.webp"))
        assertEquals("fox-image", ContentStore.file(ctx, "img/fox.webp")!!.readText())
    }

    @Test fun offlineIsNotFatal() {
        server.close()
        assertFalse(ContentStore.ensure(ctx, "animals"))
        // 自带的课不用下载
        assertTrue(ContentStore.ensure(ctx, Courses.HANZI))
        assertTrue(ContentStore.ready(ctx, Courses.MATH))
    }
}
