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

    /** 一门课：整课包（第一次一次下载完）+ 每个文件 */
    class Pack(val sha: String, val size: Long, val files: List<Entry>)

    private fun dir(ctx: Context) = File(ctx.filesDir, "content")
    private fun sp(ctx: Context) = ctx.getSharedPreferences("content", Context.MODE_PRIVATE)

    /** 下载好的文件（没有就 null） */
    fun file(ctx: Context, path: String): File? = File(dir(ctx), path).takeIf { it.isFile }

    // ---------------------------------------------------------------- 清单

    @Volatile private var index: Map<String, Pack>? = null

    fun parse(json: String): Map<String, Pack> {
        val cs = JSONObject(json).getJSONObject("courses")
        return cs.keys().asSequence().associateWith { id ->
            val o = cs.getJSONObject(id)
            val a = o.getJSONArray("files")
            val pk = o.optJSONArray("pack")
            Pack(pk?.getString(0) ?: "", pk?.getLong(1) ?: 0L,
                (0 until a.length()).map { i -> a.getJSONArray(i).let { Entry(it.getString(0), it.getString(1), it.getLong(2)) } })
        }
    }

    /** 读清单：本机有、而且不太旧就用本机的；否则联网取（阻塞，后台线程调用） */
    private fun index(ctx: Context, refresh: Boolean): Map<String, Pack>? {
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
    fun missing(ctx: Context, course: String, idx: Map<String, Pack>): List<Entry> {
        val s = sp(ctx)
        return idx[course]?.files.orEmpty().filter { e -> file(ctx, e.path) == null || s.getString("h:" + e.path, null) != e.sha }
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
     * 把这门课缺的文件下载好（阻塞，后台线程调用）。progress(已完成, 总数)：按字节算。
     * 缺得多时下载整课包（一次请求，快）；只缺几个时单个下载。
     * 返回 true = 齐了；false = 没网或服务器有问题（课照样能上：没有图的用文字卡，没有录音的用电视朗读）
     */
    fun ensure(ctx: Context, course: String, progress: (Long, Long) -> Unit = { _, _ -> }): Boolean {
        val idx = index(ctx, refresh = false) ?: return course in BUNDLED
        if (missing(ctx, course, idx).isEmpty()) return true
        // 清单可能旧了（服务器上换过文件）：重新取一次
        val idx2 = index(ctx, refresh = true) ?: idx
        val pack = idx2[course] ?: return true
        var todo = missing(ctx, course, idx2)
        if (todo.isEmpty()) return true
        if (todo.size > PACK_THRESHOLD && pack.sha.isNotEmpty()) {
            downloadPack(ctx, pack) { got -> progress(got, pack.size) }
            todo = missing(ctx, course, idx2)
        }
        // 剩下的（或者本来就缺得少）一个个下载
        val total = todo.sumOf { it.size }
        var done = 0L
        if (todo.isNotEmpty()) progress(0, total)
        for (e in todo) {
            download(ctx, e)
            done += e.size
            progress(done, total)
        }
        return missing(ctx, course, idx2).isEmpty()
    }

    /** 缺的文件超过这么多就下载整课包 */
    private const val PACK_THRESHOLD = 8
    private const val MAX_PACK = 64L * 1024 * 1024

    /** 下载整课包：核对整个包，再逐个核对包里的文件，只留下对得上的 */
    private fun downloadPack(ctx: Context, pack: Pack, progress: (Long) -> Unit): Boolean {
        if (pack.size > MAX_PACK || !Regex("^[0-9a-f]{64}$").matches(pack.sha)) return false
        val tmp = File(dir(ctx), "pack.part")
        return try {
            dir(ctx).mkdirs()
            val h = fetchTo("$base/f/${pack.sha.take(20)}.zip", tmp, MAX_PACK, progress)
            if (h != pack.sha) return false
            val want = pack.files.associateBy { it.path }
            val edit = sp(ctx).edit()
            java.util.zip.ZipInputStream(tmp.inputStream().buffered()).use { z ->
                while (true) {
                    val ze = z.nextEntry ?: break
                    val e = want[ze.name] ?: continue
                    if (!Regex("^(img|audio)/[A-Za-z0-9_.-]+$").matches(e.path) || e.size > MAX_FILE) continue
                    val bytes = z.readBytes()
                    if (sha256(bytes) != e.sha) continue
                    if (save(ctx, e.path, bytes)) edit.putString("h:" + e.path, e.sha)
                }
            }
            edit.apply()
            true
        } catch (_: Exception) {
            false
        } finally {
            tmp.delete()
        }
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun save(ctx: Context, path: String, bytes: ByteArray): Boolean {
        val dst = File(dir(ctx), path)
        dst.parentFile?.mkdirs()
        val tmp = File(dst.path + ".part")
        tmp.writeBytes(bytes)
        if (tmp.renameTo(dst)) return true
        dst.delete()
        return tmp.renameTo(dst)
    }

    /** 下载到文件，边下边算 sha256（大文件不占内存）。返回 sha256 */
    private fun fetchTo(url: String, dst: File, max: Long, progress: (Long) -> Unit): String {
        val c = Net.open(url)
        c.connectTimeout = 8000
        c.readTimeout = 20000
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            val md = MessageDigest.getInstance("SHA-256")
            var got = 0L
            var lastReport = 0L
            c.inputStream.use { input ->
                dst.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        got += n
                        if (got > max) throw java.io.IOException("too large")
                        md.update(buf, 0, n)
                        out.write(buf, 0, n)
                        if (got - lastReport > 128 * 1024) { lastReport = got; progress(got) }
                    }
                }
            }
            progress(got)
            return md.digest().joinToString("") { "%02x".format(it) }
        } finally {
            c.disconnect()
        }
    }

    private fun download(ctx: Context, e: Entry): Boolean {
        if (e.size > MAX_FILE || !Regex("^(img|audio)/[A-Za-z0-9_.-]+$").matches(e.path) || !Regex("^[0-9a-f]{64}$").matches(e.sha)) return false
        val ext = e.path.substringAfterLast('.', "")
        return try {
            val bytes = get("$base/f/${e.sha.take(20)}.$ext", MAX_FILE)
            if (sha256(bytes) != e.sha || !save(ctx, e.path, bytes)) return false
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
