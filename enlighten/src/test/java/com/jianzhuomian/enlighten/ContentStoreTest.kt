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

    /** 发布一门课：单个文件 + 整课包。tamper：把这个文件改坏；badPack：整课包改坏 */
    private fun publish(entries: Map<String, ByteArray>, tamper: String? = null, badPack: Boolean = false) {
        val list = entries.map { (path, b) ->
            val h = sha(b)
            files["/dist/enlighten/f/${h.take(20)}.${path.substringAfterLast('.')}"] = if (path == tamper) b + byteArrayOf(1) else b
            "[\"$path\",\"$h\",${b.size}]"
        }
        val zipBytes = java.io.ByteArrayOutputStream().also { bo ->
            java.util.zip.ZipOutputStream(bo).use { z ->
                for ((path, b) in entries) { z.putNextEntry(java.util.zip.ZipEntry(path)); z.write(if (path == tamper) b + byteArrayOf(1) else b); z.closeEntry() }
            }
        }.toByteArray()
        val ph = sha(zipBytes)
        files["/dist/enlighten/f/${ph.take(20)}.zip"] = if (badPack) zipBytes + byteArrayOf(0) else zipBytes
        files["/dist/enlighten/index.json"] = """{"version":"1","courses":{"animals":{"pack":["$ph",${zipBytes.size}],"files":[${list.joinToString(",")}]}}}""".toByteArray()
    }

    private fun many(n: Int) = (1..n).associate { "img/a$it.webp" to "image-$it".toByteArray() }

    @Test fun downloadsWholeCourseInOnePack() {
        publish(many(20))
        // 服务器上的单个文件都删掉，只留整课包和清单：能下全就证明是从整课包里拿到的
        files.keys.removeAll { it.endsWith(".webp") }
        var last = 0L to 0L
        assertTrue(ContentStore.ensure(ctx, "animals") { d, t -> last = d to t })
        for (i in 1..20) assertEquals("image-$i", ContentStore.file(ctx, "img/a$i.webp")!!.readText())
        assertTrue(last.first == last.second && last.second > 0)
    }

    @Test fun badPackFallsBackToSingleFiles() {
        publish(many(12), badPack = true)
        assertTrue(ContentStore.ensure(ctx, "animals"))
        assertEquals("image-12", ContentStore.file(ctx, "img/a12.webp")!!.readText())
    }

    @Test fun tamperedFileInsidePackIsRejected() {
        publish(many(12), tamper = "img/a3.webp")
        assertFalse(ContentStore.ensure(ctx, "animals"))
        assertNull(ContentStore.file(ctx, "img/a3.webp"))
        assertEquals("image-4", ContentStore.file(ctx, "img/a4.webp")!!.readText())
    }

    @Test fun downloadsAndVerifies() {
        publish(mapOf("img/fox.webp" to "fox-image".toByteArray(), "audio/0123456789abcdef.mp3" to "audio".toByteArray()))
        assertFalse(ContentStore.ready(ctx, "animals"))
        var last = 0L to 0L
        assertTrue(ContentStore.ensure(ctx, "animals") { d, t -> last = d to t })
        assertEquals(last.second, last.first)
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
