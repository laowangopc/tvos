package com.jianzhuomian.quiz

import com.jianzhuomian.core.Net
import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 在线题库：订阅一个 HTTPS 地址，定期检查更新。不需要自己的服务器，题库放在任何能公开访问的地方都行
 * （公开的 GitHub 仓库 + jsDelivr、Gitee、对象存储、静态网站……）。
 *
 * 地址指向清单文件 index.json：
 *   {"version": "内容摘要", "updated": "2026-11-04", "files": ["primary.json", "middle.json"]}
 * files 是相对清单的路径。版本号变化时才下载；每道题都要校验，全部成功后才替换旧的在线题库。
 */
object QuestionSync {
    private const val TAG = "QuestionSync"

    /** 默认地址：自己服务器上的 /dist/questions/index.json（由 gradle.properties 的 remoteServer 生成；为空时需在设置里填写） */
    val DEFAULT_URL: String = BuildConfig.QUESTIONS_URL

    private const val CHECK_EVERY_MS = 12 * 60 * 60 * 1000L
    private const val MAX_MANIFEST = 64 * 1024
    private const val MAX_FILE = 4 * 1024 * 1024
    private const val MAX_FILES = 40
    private val NAME = Regex("""^[A-Za-z0-9._-]{1,64}\.json$""")

    class Result(val ok: Boolean, val updated: Boolean, val message: String)

    @Volatile
    private var running = false

    /** 只给单元测试用（本地测试服务器是 http） */
    internal var requireHttps = true

    fun dir(ctx: Context) = File(ctx.filesDir, "questions-online")

    /** 定时调用（每次都很便宜）：开着自动更新、距上次检查超过 12 小时才真的去联网 */
    fun maybeSync(ctx: Context) {
        // 在线题库自动更新是会员功能；免费版用应用自带的题库（升级应用时一起更新）
        if (!Prefs.syncEnabled || running || Prefs.syncUrl.isBlank() || !com.jianzhuomian.core.Pro.on(ctx)) return
        if (System.currentTimeMillis() - Prefs.syncCheckedAt < CHECK_EVERY_MS) return
        val app = ctx.applicationContext
        Thread { sync(app) }.start()
    }

    /** 立即检查（在后台线程调用） */
    @Synchronized
    fun sync(ctx: Context, url: String = Prefs.syncUrl): Result {
        running = true
        try {
            Prefs.syncCheckedAt = System.currentTimeMillis()
            val r = try {
                doSync(ctx, url)
            } catch (e: Exception) {
                Log.w(TAG, "题库更新失败", e)
                Result(false, false, friendly(e))
            }
            Prefs.syncStatus = r.message
            Prefs.syncOk = r.ok
            return r
        } finally {
            running = false
        }
    }

    private fun doSync(ctx: Context, url: String): Result {
        if (url.isBlank()) return Result(false, false, "还没有设置题库地址")
        val base = URL(url)
        if (requireHttps && base.protocol != "https") return Result(false, false, "地址必须以 https:// 开头")
        val manifest = JSONObject(fetch(base, MAX_MANIFEST))
        val version = manifest.optString("version").ifEmpty { return Result(false, false, "清单里缺少 version") }
        val files = manifest.optJSONArray("files") ?: return Result(false, false, "清单里缺少 files")
        val target = dir(ctx)
        if (version == Prefs.syncVersion && url == Prefs.syncVersionUrl && target.isDirectory) {
            return Result(true, false, "已是最新")
        }
        if (files.length() == 0 || files.length() > MAX_FILES) return Result(false, false, "清单里的文件数量不对")

        // 先下载到临时目录，全部成功再替换
        val tmp = File(ctx.filesDir, "questions-online.tmp").apply { deleteRecursively(); mkdirs() }
        var total = 0
        var skipped = 0
        for (i in 0 until files.length()) {
            val name = files.optString(i)
            if (!NAME.matches(name) || name == QuestionBank.MANIFEST) return Result(false, false, "文件名不合法：$name")
            val parsed = QuestionCheck.parseArray(fetch(URL(base, name), MAX_FILE), name)
            total += parsed.questions.size
            skipped += parsed.skipped
            val arr = JSONArray()
            parsed.questions.forEach { arr.put(QuestionCheck.toJson(it)) }
            File(tmp, name).writeText(arr.toString(), Charsets.UTF_8)
        }
        if (total == 0) {
            tmp.deleteRecursively()
            return Result(false, false, "没有找到合格的题目")
        }
        target.deleteRecursively()
        if (!tmp.renameTo(target)) return Result(false, false, "保存失败")
        Prefs.syncVersion = version
        Prefs.syncVersionUrl = url
        Prefs.syncCount = total
        Prefs.syncUpdatedAt = System.currentTimeMillis()
        QuestionBank.reloadNow(ctx)
        return Result(true, true, "已更新 $total 题" + if (skipped > 0) "，跳过 $skipped 道格式不对的题" else "")
    }

    /** 恢复为只用内置题库 */
    fun clear(ctx: Context) {
        dir(ctx).deleteRecursively()
        Prefs.syncVersion = ""
        Prefs.syncCount = 0
        Prefs.syncStatus = ""
        QuestionBank.reload()
        QuestionBank.preload(ctx)
    }

    private fun fetch(u: URL, max: Int): String {
        val c = Net.open(u)
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) tvos-quiz")
        c.setRequestProperty("Accept", "application/json")
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            val bytes = c.inputStream.use { input ->
                val buf = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    buf.write(chunk, 0, n)
                    if (buf.size() > max) throw java.io.IOException("文件太大")
                }
                buf.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
    }

    private fun friendly(e: Exception): String = when {
        e is java.net.UnknownHostException -> "连不上网络"
        e is java.net.SocketTimeoutException -> "网络超时"
        e.message?.startsWith("HTTP 404") == true -> "地址不存在（404）。请确认题库仓库是公开的、地址填写正确"
        e.message?.startsWith("HTTP 403") == true -> "没有访问权限（403）"
        e.message?.startsWith("HTTP") == true -> "服务器返回 ${e.message}"
        e is org.json.JSONException -> "文件格式不对"
        else -> e.message ?: "更新失败"
    }
}
