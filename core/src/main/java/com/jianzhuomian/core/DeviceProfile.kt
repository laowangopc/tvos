package com.jianzhuomian.core

import com.jianzhuomian.core.Net
import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 适配档案库：每个电视型号该怎么设默认桌面、开无障碍、加后台白名单，以及已知的坑，
 * 都写成数据（JSON），而不是写死在代码里。
 *
 * - 内置一份 assets/device/profiles.json（随包发布）。
 * - 可以从一个 HTTPS 地址在线更新（自己服务器上的 /dist/device-profiles.json），新收录的型号无需升级应用。
 * - 按设备的 matchKey 正则匹配；匹配不到就用通用指引。
 *
 * 每搞定一台新电视，把它的办法补成一条档案推上去，所有同型号用户都自动受益。
 */
object DeviceProfile {

    /** 一条适配档案 */
    class Profile(
        val name: String,
        private val matchKey: Regex?,
        private val minSdk: Int,
        private val maxSdk: Int,
        val notes: String,
        /** 分步指引：home / overlay / accessibility / whitelist / install 等 */
        val steps: Map<String, List<String>>,
        val knownIssues: List<String>,
        val forceLowEnd: Boolean,
    ) {
        fun matches(i: Device.Info): Boolean {
            if (matchKey != null && !matchKey.containsMatchIn(i.matchKey)) return false
            if (i.sdk < minSdk || i.sdk > maxSdk) return false
            return true
        }
    }

    @Volatile
    private var cache: List<Profile>? = null

    fun reload() {
        cache = null
    }

    fun all(ctx: Context): List<Profile> = cache ?: synchronized(this) {
        cache ?: load(ctx).also { cache = it }
    }

    /** 返回最匹配的一条；匹配不到返回 null（界面上回退到通用指引） */
    fun match(ctx: Context, info: Device.Info = Device.info(ctx)): Profile? =
        all(ctx).firstOrNull { it.matches(info) }

    private fun load(ctx: Context): List<Profile> {
        val out = ArrayList<Profile>()
        // 在线档案优先（排在前面，先匹配），内置垫底
        onlineFile(ctx).takeIf { it.isFile }?.let { parse(it.readText(Charsets.UTF_8), out) }
        try {
            ctx.assets.open("device/profiles.json").bufferedReader(Charsets.UTF_8).use { parse(it.readText(), out) }
        } catch (e: Exception) {
            Log.e("DeviceProfile", "内置档案读取失败", e)
        }
        return out
    }

    private fun parse(json: String, out: MutableList<Profile>) {
        try {
            val arr = JSONObject(json).optJSONArray("profiles") ?: return
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val steps = LinkedHashMap<String, List<String>>()
                o.optJSONObject("steps")?.let { s ->
                    for (k in s.keys()) steps[k] = s.getJSONArray(k).let { a -> (0 until a.length()).map { a.getString(it) } }
                }
                out += Profile(
                    name = o.optString("name", "未命名"),
                    matchKey = o.optString("match").takeIf { it.isNotBlank() }?.let { runCatching { Regex(it) }.getOrNull() },
                    minSdk = o.optInt("minSdk", 0),
                    maxSdk = o.optInt("maxSdk", 999),
                    notes = o.optString("notes", ""),
                    steps = steps,
                    knownIssues = o.optJSONArray("known_issues")
                        ?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
                    forceLowEnd = o.optBoolean("low_end", false),
                )
            }
        } catch (e: Exception) {
            Log.e("DeviceProfile", "档案格式错误", e)
        }
    }

    // ---- 在线更新（可选）

    private fun onlineFile(ctx: Context) = File(ctx.filesDir, "device-profiles.json")

    /** 在后台线程调用。成功返回 true 并刷新缓存。 */
    fun sync(ctx: Context, url: String): Boolean = try {
        val text = fetch(url, 512 * 1024)
        JSONObject(text).getJSONArray("profiles") // 先校验能解析
        onlineFile(ctx).writeText(text, Charsets.UTF_8)
        reload()
        true
    } catch (e: Exception) {
        Log.w("DeviceProfile", "档案更新失败", e)
        false
    }

    private fun fetch(urlStr: String, max: Int): String {
        val c = Net.open(URL(urlStr))
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) tvos-manager")
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes().also { b -> if (b.size > max) throw java.io.IOException("太大") } }
                .toString(Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
    }
}
