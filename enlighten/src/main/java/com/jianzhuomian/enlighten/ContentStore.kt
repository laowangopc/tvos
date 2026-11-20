package com.jianzhuomian.enlighten

import android.content.Context
import com.jianzhuomian.core.Net
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * 课程内容（插图、录音）用到时再下载。
 *
 * 应用里只打包了识字第 1 级、数学启蒙和通用的话；其余课程第一次打开时，从服务器
 * <服务器>/dist/enlighten/ 下载这门课的文件，存在本机，以后不用再下载。
 *   index.json：{"version": "...", "courses": {"课程": [["img/cat.webp", "sha256", 大小], ...]}}
 *   f/<sha256 前 20 位>.<后缀>：文件本身（地址由内容决定，内容变了地址就变）
 * 每个文件下载后都核对 sha256，对不上就不用。
 */
object ContentStore {
    /** 仅供测试替换服务器地址 */
    var baseOverride: String? = null
    private val base get() = (baseOverride ?: com.jianzhuomian.core.BuildConfig.REMOTE_SERVER.trimEnd('/') + "/dist/enlighten").trimEnd('/')

    private const val INDEX_MAX_AGE = 6 * 3600_000L
    private const val MAX_FILE = 4L * 1024 * 1024

    class Entry(val path: String, val sha: String, val size: Long)

    private fun dir(ctx: Context) = File(ctx.filesDir, "content")
    private fun sp(ctx: Context) = ctx.getSharedPreferences("content", Context.MODE_PRIVATE)

    /** 下载好的文件（没有就 null） */
    fun file(ctx: Context, path: String): File? = File(dir(ctx), path).takeIf { it.isFile }

    // ---------------------------------------------------------------- 清单

    @Volatile private var index: Map<String, List<Entry>>? = null

    fun parse(json: String): Map<String, List<Entry>> {
        val cs = JSONObject(json).getJSONObject("courses")
        return cs.keys().asSequence().associateWith { id ->
            val a = cs.getJSONArray(id)
            (0 until a.length()).map { i -> a.getJSONArray(i).let { Entry(it.getString(0), it.getString(1), it.getLong(2)) } }
        }
    }

    /** 读清单：本机有、而且不太旧就用本机的；否则联网取（阻塞，后台线程调用） */
    private fun index(ctx: Context, refresh: Boolean): Map<String, List<Entry>>? {
        val local = File(dir(ctx), "index.json")
        val fresh = System.currentTimeMillis() - sp(ctx).getLong("index_at", 0) < INDEX_MAX_AGE
        if (!refresh && fresh) index?.let { return it }
        if (!refresh && fresh && local.isFile) return try { parse(local.readText()).also { index = it } } catch (_: Exception) { null }
        return try {
            val text = get("$base/index.json", 2L * 1024 * 1024).toString(Charsets.UTF_8)
            val parsed = parse(text)
            dir(ctx).mkdirs()
            local.writeText(text)
            sp(ctx).edit().putLong("index_at", System.currentTimeMillis()).apply()
            index = parsed
            parsed
        } catch (_: Exception) {
            // 没网：用本机旧清单
            if (local.isFile) try { parse(local.readText()).also { index = it } } catch (_: Exception) { null } else null
        }
    }

    // ---------------------------------------------------------------- 下载

    /** 这门课还缺哪些文件。打包在应用里的课返回空 */
    fun missing(ctx: Context, course: String, idx: Map<String, List<Entry>>): List<Entry> {
        val s = sp(ctx)
        return idx[course].orEmpty().filter { e -> file(ctx, e.path) == null || s.getString("h:" + e.path, null) != e.sha }
    }

    /** 这门课的文件是不是都在本机（不联网，界面线程可以调） */
    /** 仅供测试：当作已经下载好 / 还没下载 */
    var readyOverride: Boolean? = null

    fun ready(ctx: Context, course: String): Boolean {
        readyOverride?.let { return it }
        val idx = index ?: File(dir(ctx), "index.json").takeIf { it.isFile }?.let { try { parse(it.readText()).also { p -> index = p } } catch (_: Exception) { null } }
            ?: return course in BUNDLED
        if (course !in idx) return true
        return missing(ctx, course, idx).isEmpty()
    }

    /** 应用里自带的课 */
    val BUNDLED = setOf(Courses.HANZI, Courses.MATH)

    /**
     * 把这门课缺的文件下载好（阻塞，后台线程调用）。progress(已完成, 总数)。
     * 返回 true = 齐了；false = 没网或服务器有问题（课照样能上：没有图的用文字卡，没有录音的用电视朗读）
     */
    fun ensure(ctx: Context, course: String, progress: (Int, Int) -> Unit = { _, _ -> }): Boolean {
        val idx = index(ctx, refresh = false) ?: return course in BUNDLED
        var todo = missing(ctx, course, idx)
        if (todo.isEmpty()) return true
        // 清单可能旧了（服务器上换过文件）：重新取一次
        val idx2 = index(ctx, refresh = true) ?: idx
        todo = missing(ctx, course, idx2)
        var done = 0
        progress(0, todo.size)
        var ok = true
        for (e in todo) {
            if (!download(ctx, e)) ok = false
            progress(++done, todo.size)
        }
        return ok && missing(ctx, course, idx2).isEmpty()
    }

    private fun download(ctx: Context, e: Entry): Boolean {
        if (e.size > MAX_FILE || !Regex("^(img|audio)/[A-Za-z0-9_.-]+$").matches(e.path) || !Regex("^[0-9a-f]{64}$").matches(e.sha)) return false
        val ext = e.path.substringAfterLast('.', "")
        return try {
            val bytes = get("$base/f/${e.sha.take(20)}.$ext", MAX_FILE)
            val h = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            if (h != e.sha) return false
            val dst = File(dir(ctx), e.path)
            dst.parentFile?.mkdirs()
            val tmp = File(dst.path + ".part")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(dst)) { dst.delete(); if (!tmp.renameTo(dst)) return false }
            sp(ctx).edit().putString("h:" + e.path, e.sha).apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun get(url: String, max: Long): ByteArray {
        val c = Net.open(url)
        c.connectTimeout = 8000
        c.readTimeout = 15000
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > max) throw java.io.IOException("too large")
                }
                return out.toByteArray()
            }
        } finally {
            c.disconnect()
        }
    }

    /** 仅供测试 */
    internal fun resetForTest() { index = null }
}
