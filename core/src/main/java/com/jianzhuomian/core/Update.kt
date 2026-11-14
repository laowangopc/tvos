package com.jianzhuomian.core

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 自动升级。应用是侧载安装的，没有应用市场帮忙推送新版本，所以自己检查。
 *
 * 升级清单 update.json（由 tools/make_update.py 生成，和 APK 一起发布）：
 *   {"version_code": 5, "version_name": "2.3.0", "notes": "更新说明",
 *    "apps": {"com.jianzhuomian.launcher": {"url": "launcher.apk", "sha256": "…", "size": 123456}, …}}
 * url 可以是完整地址，也可以是相对于 update.json 的文件名。
 *
 * 安全：下载后先核对 SHA-256，安装前还要核对 APK 的签名和当前应用一致（见电视管家的 UpdateActivity）；
 * 系统本身也会拒绝签名不同的覆盖安装。所以即使下载地址被劫持，也装不上别人的包。
 */
object Update {
    private const val KEY_CODE = "update_code"
    private const val KEY_NAME = "update_name"
    private const val KEY_CHECKED = "update_checked"
    private const val INTERVAL_MS = 24 * 3600_000L
    private const val MAX_APK = 50 * 1024 * 1024

    /** 仅供单元测试：替换清单地址（允许 http） */
    var urlOverride: String? = null

    val url: String? get() = urlOverride ?: BuildConfig.UPDATE_URL.takeIf { it.startsWith("https://") }
    val configured: Boolean get() = url != null

    class App(val pkg: String, val url: String, val sha256: String, val size: Long)
    class Manifest(val versionCode: Int, val versionName: String, val notes: String, val apps: List<App>)

    /** 上次检查时发现的最新版本号是否比当前新（不联网，读缓存） */
    fun available(): Boolean = Family.getLong(KEY_CODE) > BuildConfig.VERSION_CODE
    fun latestName(): String = Family.get(KEY_NAME).orEmpty()

    /** 后台每天检查一次，只记下有没有新版本，不自动安装 */
    fun maybeCheck(ctx: Context) {
        if (!configured || !Legal.accepted()) return
        Family.init(ctx)
        if (System.currentTimeMillis() - Family.getLong(KEY_CHECKED) < INTERVAL_MS) return
        Family.put(KEY_CHECKED, System.currentTimeMillis().toString())
        Thread { fetch() }.start()
    }

    /** 取升级清单（阻塞）。失败返回 null */
    fun fetch(): Manifest? {
        val u = url ?: return null
        return try {
            val text = String(get(u, 256 * 1024) ?: return null)
            parse(text, u)?.also {
                Family.putAll(mapOf(KEY_CODE to it.versionCode.toString(), KEY_NAME to it.versionName))
            }
        } catch (_: Exception) {
            null
        }
    }

    fun parse(text: String, baseUrl: String): Manifest? = try {
        val o = JSONObject(text)
        val apps = o.getJSONObject("apps")
        val list = ArrayList<App>()
        for (pkg in apps.keys()) {
            val a = apps.getJSONObject(pkg)
            val sha = a.getString("sha256").lowercase()
            if (pkg !in Peers.ALL || !Regex("^[0-9a-f]{64}$").matches(sha)) continue // 只升级我们自己的三个应用
            val raw = a.getString("url")
            val full = if (raw.startsWith("https://") || (urlOverride != null && raw.startsWith("http://"))) raw
            else baseUrl.substringBeforeLast('/') + "/" + raw.trimStart('/')
            list += App(pkg, full, sha, a.optLong("size"))
        }
        Manifest(o.getInt("version_code"), o.optString("version_name"), o.optString("notes"), list)
    } catch (_: Exception) {
        null
    }

    /** 下载一个 APK 到 [dest] 并核对 SHA-256。成功返回 true；不对就删掉文件 */
    fun download(app: App, dest: File): Boolean {
        try {
            val md = MessageDigest.getInstance("SHA-256")
            val c = URL(app.url).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            try {
                if (c.responseCode != 200) return false
                var total = 0L
                c.inputStream.use { input ->
                    dest.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_APK) throw IllegalStateException("too large")
                            md.update(buf, 0, n)
                            out.write(buf, 0, n)
                        }
                    }
                }
            } finally {
                c.disconnect()
            }
            if (md.digest().joinToString("") { "%02x".format(it) } == app.sha256) return true
        } catch (_: Exception) {
        }
        dest.delete()
        return false
    }

    private fun get(u: String, max: Int): ByteArray? {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        return try {
            if (c.responseCode != 200) null else c.inputStream.use { it.readBytes() }.takeIf { it.size <= max }
        } finally {
            c.disconnect()
        }
    }
}
