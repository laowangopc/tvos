package com.jianzhuomian.quiz

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** 在线题库：用本地 HTTP 服务器模拟题库地址，走真实的下载、校验、合并流程。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class QuestionSyncTest {

    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private lateinit var server: ServerSocket
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val url get() = "http://127.0.0.1:${server.localPort}/q/index.json"

    /** 极简 HTTP 服务器：只处理 GET，按路径返回 files 里的内容，找不到就 404 */
    private fun serve(c: Socket) = c.use {
        val reader = c.getInputStream().bufferedReader()
        val path = reader.readLine()?.split(" ")?.getOrNull(1) ?: return
        while (!reader.readLine().isNullOrEmpty()) { /* 跳过请求头 */ }
        val body = files[path.removePrefix("/q/")]?.toByteArray()
        val out = c.getOutputStream()
        val head = if (body == null) "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        else "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray())
        if (body != null) out.write(body)
        out.flush()
    }

    @Before
    fun setUp() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val c = try { server.accept() } catch (_: Exception) { break }
                thread(isDaemon = true) { serve(c) }
            }
        }
        Prefs.init(ctx)
        QuestionSync.requireHttps = false
        QuestionSync.clear(ctx)
    }

    @After
    fun tearDown() = server.close()

    private fun q(s: String, g: Int, text: String, a: String, vararg w: String) =
        JSONObject().put("s", s).put("g", g).put("q", text).put("a", a).put("w", JSONArray(w.toList()))

    private fun publish(version: String, vararg f: Pair<String, JSONArray>) {
        files.clear()
        f.forEach { (n, arr) -> files[n] = arr.toString() }
        files["index.json"] = JSONObject().put("version", version).put("files", JSONArray(f.map { it.first })).toString()
    }

    private fun bank() = QuestionBank.get(ctx).all

    @Test
    fun downloadsValidQuestionsAndSkipsBadOnes() {
        publish("v1", "extra.json" to JSONArray()
            .put(q("语文", 3, "“春眠不觉晓”的作者是？", "孟浩然", "李白", "杜甫", "王维"))
            .put(q("火星语", 3, "未知科目", "a", "b", "c", "d"))          // 科目不对
            .put(q("数学", 13, "年级超范围", "1", "2", "3", "4"))          // 年级不对
            .put(q("英语", 3, "选项重复", "cat", "cat", "dog", "pig"))      // 选项重复
            .put(q("英语", 3, "只有两个干扰项", "cat", "dog", "pig")))      // 干扰项不够

        val before = bank().size
        val r = QuestionSync.sync(ctx, url)
        assertTrue(r.message, r.ok)
        assertTrue(r.updated)
        assertTrue(r.message, r.message.contains("跳过 4"))
        assertEquals(1, Prefs.syncCount)
        assertEquals(before + 1, bank().size)
        assertNotNull(bank().firstOrNull { it.text == "“春眠不觉晓”的作者是？" })

        // 版本没变：不重复下载
        val again = QuestionSync.sync(ctx, url)
        assertTrue(again.ok)
        assertFalse(again.updated)
    }

    @Test
    fun onlineVersionOverridesBundledQuestionWithSameText() {
        val bundled = bank().first { it.subject == "语文" }
        publish("v1", "fix.json" to JSONArray().put(
            q(bundled.subject, bundled.grade, bundled.text, "修正后的答案", "错1", "错2", "错3").put("e", "远程修正")
        ))
        val before = bank().size
        assertTrue(QuestionSync.sync(ctx, url).ok)
        val now = bank().filter { it.subject == bundled.subject && it.text == bundled.text }
        assertEquals("同一道题只保留一份", 1, now.size)
        assertEquals("修正后的答案", now[0].answer)
        assertEquals("远程修正", now[0].explain)
        assertEquals(before, bank().size)
    }

    @Test
    fun newVersionReplacesOldOnlineSet() {
        publish("v1", "a.json" to JSONArray().put(q("历史", 8, "旧题", "对", "错1", "错2", "错3")))
        assertTrue(QuestionSync.sync(ctx, url).ok)
        assertNotNull(bank().firstOrNull { it.text == "旧题" })

        publish("v2", "b.json" to JSONArray().put(q("历史", 8, "新题", "对", "错1", "错2", "错3")))
        val r = QuestionSync.sync(ctx, url)
        assertTrue(r.updated)
        assertNull(bank().firstOrNull { it.text == "旧题" })
        assertNotNull(bank().firstOrNull { it.text == "新题" })
    }

    @Test
    fun failedUpdateKeepsExistingQuestions() {
        publish("v1", "a.json" to JSONArray().put(q("地理", 7, "保留题", "对", "错1", "错2", "错3")))
        assertTrue(QuestionSync.sync(ctx, url).ok)

        // 清单里出现不合法的文件名（比如想跳出目录）：拒绝，不动已有题库
        files["index.json"] = JSONObject().put("version", "v2").put("files", JSONArray().put("../../evil.json")).toString()
        val r1 = QuestionSync.sync(ctx, url)
        assertFalse(r1.ok)
        assertNotNull(bank().firstOrNull { it.text == "保留题" })

        // 地址失效（404）：给出看得懂的提示，不动已有题库
        files.clear()
        val r2 = QuestionSync.sync(ctx, url)
        assertFalse(r2.ok)
        assertTrue(r2.message, r2.message.contains("404"))
        assertNotNull(bank().firstOrNull { it.text == "保留题" })
        assertEquals("v1", Prefs.syncVersion)
    }

    @Test
    fun rejectsPlainHttpInRealUse() {
        QuestionSync.requireHttps = true
        val r = QuestionSync.sync(ctx, url)
        assertFalse(r.ok)
        assertTrue(r.message.contains("https"))
    }

    @Test
    fun bundledManifestIsNotParsedAsQuestions() {
        // assets 里的 index.json 是清单，不是题目；内置题库应该完整加载 403 题
        assertTrue(bank().size >= 400)
    }
}
