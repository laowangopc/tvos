package com.tvos.core

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 手机远程管理：和我们的服务器（server/app.py）通信的公共部分。
 *
 * 电视的身份 = 本机编号 + 设备密钥。密钥由系统设备标识算出：
 *   - 重装应用后不变，不会因为重装而和服务器"对不上号"；
 *   - 和本机编号用的是不同的哈希，知道本机编号（它是半公开的）推不出密钥。
 *
 * 所有方法都是阻塞的，请在后台线程调用。
 */
object Remote {
    /** 仅供单元测试：替换服务器地址（允许 http） */
    var baseOverride: String? = null

    val base: String? get() = baseOverride ?: BuildConfig.REMOTE_SERVER.takeIf { it.startsWith("https://") }

    val enabled: Boolean get() = base != null

    class Result(val status: Int, val json: JSONObject?) {
        val ok get() = status == 200 && json != null
        /** 服务器给出的中文提示；网络不通时为 null */
        val message: String? get() = json?.optString("message")?.takeIf { it.isNotEmpty() }
    }

    fun secret(ctx: Context): String =
        MessageDigest.getInstance("SHA-256").digest("tvos-secret:${License.rawId(ctx)}".toByteArray())
            .joinToString("") { "%02x".format(it) }

    /** 带上本机身份的请求体 */
    fun identity(ctx: Context): JSONObject =
        JSONObject().put("device", License.deviceCode(ctx)).put("secret", secret(ctx))

    fun post(path: String, body: JSONObject): Result {
        val b = base ?: return Result(0, null)
        return try {
            val c = URL(b.trimEnd('/') + path).openConnection() as HttpURLConnection
            try {
                c.requestMethod = "POST"
                c.connectTimeout = 8000
                c.readTimeout = 8000
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = c.responseCode
                val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { s ->
                    val buf = s.readBytes()
                    if (buf.size > 64 * 1024) null else String(buf)
                }
                Result(code, text?.let { runCatching { JSONObject(it) }.getOrNull() })
            } finally {
                c.disconnect()
            }
        } catch (_: Exception) {
            Result(0, null)
        }
    }

    /** 申请一个绑定二维码（10 分钟有效，只能扫一次） */
    fun pair(ctx: Context): Result = post("/api/tv/pair", identity(ctx))

    fun pairStatus(ctx: Context, code: String): Result = post("/api/tv/pair_status", identity(ctx).put("code", code))

    fun unbindAll(ctx: Context): Result = post("/api/tv/unbind_all", identity(ctx))
}
