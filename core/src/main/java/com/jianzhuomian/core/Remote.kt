package com.jianzhuomian.core

import com.jianzhuomian.core.Net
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

    /** 这个版本是否带有联网服务（决定界面上显不显示相关入口） */
    val configured: Boolean get() = base != null

    /** 是否可以联网：除了配置了服务器，还要家长同意过隐私政策 */
    val enabled: Boolean get() = base != null && (baseOverride != null || Legal.accepted())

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
        if (!enabled) return Result(0, null)
        val b = base ?: return Result(0, null)
        return try {
            val c = Net.open(URL(b.trimEnd('/') + path))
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

    /** 取二进制内容（比如家人留言里的照片）。失败或超过 max 字节时返回 null */
    fun fetch(path: String, body: JSONObject, max: Int = 1024 * 1024): ByteArray? {
        if (!enabled) return null
        val b = base ?: return null
        return try {
            val c = Net.open(URL(b.trimEnd('/') + path))
            try {
                c.requestMethod = "POST"
                c.connectTimeout = 8000
                c.readTimeout = 15000
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                if (c.responseCode != 200) return null
                c.inputStream.use { s ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = s.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > max) return null
                    }
                    out.toByteArray()
                }
            } finally {
                c.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }

    /** 申请一个绑定二维码（10 分钟有效，只能扫一次） */
    fun pair(ctx: Context): Result = post("/api/tv/pair", identity(ctx))

    fun pairStatus(ctx: Context, code: String): Result = post("/api/tv/pair_status", identity(ctx).put("code", code))

    fun unbindAll(ctx: Context): Result = post("/api/tv/unbind_all", identity(ctx))

    // ---- 在线付款

    /** 服务器是否支持在线付款，以及有哪些套餐（价格单位：分） */
    fun plans(ctx: Context): Result = post("/api/tv/plans", identity(ctx))

    /** 下单，拿到付款二维码的内容（汇付收银台链接）。带上现有证书，续费才能在原到期日上累加 */
    fun order(ctx: Context, plan: String): Result {
        val body = identity(ctx).put("plan", plan)
        Family.get(License.KEY_TOKEN)?.takeIf { it.isNotBlank() }?.let { body.put("license", it) }
        return post("/api/tv/order", body)
    }

    fun orderStatus(ctx: Context, order: String): Result = post("/api/tv/order_status", identity(ctx).put("order", order))

    /** 免费试用（每台电视一次） */
    fun trial(ctx: Context): Result = post("/api/tv/trial", withLicense(identity(ctx)))

    /** 兑换激活码 */
    fun redeem(ctx: Context, code: String): Result = post("/api/tv/redeem", withLicense(identity(ctx)).put("code", code))

    private fun withLicense(body: JSONObject): JSONObject {
        Family.get(License.KEY_TOKEN)?.takeIf { it.isNotBlank() }?.let { body.put("license", it) }
        return body
    }

    /** 价格（分）→ ¥9.9 / ¥99 */
    fun yuan(fen: Int): String = if (fen % 100 == 0) "¥${fen / 100}" else "¥%.2f".format(fen / 100.0).trimEnd('0')
}
