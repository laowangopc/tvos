package com.jianzhuomian.core

import com.jianzhuomian.core.Net
import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.UUID

/**
 * 家长会员授权。
 *
 * 授权证书由我们的签发工具（tools/license.py）用私钥签名，应用里只有公钥：
 *   - 离线即可验证，不依赖服务器在线；
 *   - 证书绑定"本机编号"，拷到别的电视上无效；
 *   - 私钥从不进入应用和仓库，没有私钥就伪造不出证书（破解者只能改代码，拿不到之后的在线内容）。
 *
 * 证书格式：TVOS1.<payload base64url>.<ECDSA P-256 / SHA-256 签名 base64url>
 *   payload = {"v":1,"device":"ABCDEFGHJK","plan":"family","features":[...],"iat":毫秒,"exp":毫秒}
 *
 * 证书的下发：电视按 [BuildConfig.LICENSE_URL] + 本机编号 去取（自己服务器上的 /l/<本机编号>），
 * 取到后存进 Family，桌面 / 答题 / 管家三个应用共享。
 */
object License {
    const val PREFIX = "TVOS1"
    const val KEY_TOKEN = "license"
    private const val KEY_SEEN = "license_seen" // 见过的最晚时间：防止把电视时间往回调来延长会员
    private const val KEY_DEVICE_FALLBACK = "device_uuid"
    private const val KEY_CHECKED = "license_checked"
    private const val SYNC_INTERVAL_MS = 12 * 3600_000L
    private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // 去掉了容易看错的 I O 0 1

    /** 会员功能（以后逐步上线） */
    object Feature {
        const val REMOTE = "remote"         // 手机远程管理
        const val REPORT = "report"         // 学习周报
        const val TEXTBOOK = "textbook"     // 教材版本同步题库
        const val MULTI_CHILD = "multi_child"
    }

    class Info(
        val device: String,
        val plan: String,
        val features: Set<String>,
        val issuedAt: Long,
        val expiresAt: Long,
    ) {
        fun active(now: Long) = now < expiresAt
        /** 退款等原因被撤销（服务器签发的"没有权益"的证书） */
        val revoked get() = plan == "revoked"
    }

    /** 现在是不是有效会员（被撤销的不算） */
    fun isMember(ctx: Context): Boolean = (check(ctx) as? Check.Valid)?.info?.revoked == false

    sealed class Check {
        data class Valid(val info: Info) : Check()
        data class Expired(val info: Info) : Check()
        data class Invalid(val reason: String) : Check()
        object None : Check()
    }

    /** 这个版本是否启用了会员（开发版没有配置公钥时不启用，所有功能照常可用） */
    val enabled: Boolean get() = BuildConfig.LICENSE_PUBLIC_KEY.isNotEmpty() || keyOverride != null

    // ---------------------------------------------------------------- 本机编号

    @Volatile private var cachedCode: String? = null

    /**
     * 本机编号：10 位，方便家长念给客服或扫码。
     * 来自系统的 ANDROID_ID（Android 8 起按签名区分，三个应用拿到的相同；恢复出厂设置后会变，需要重新绑定）。
     */
    fun deviceCode(ctx: Context): String = cachedCode ?: codeFor(rawId(ctx)).also { cachedCode = it }

    /** 系统设备标识原文。只在本机使用（算本机编号、算远程管理的设备密钥），从不上传 */
    @SuppressLint("HardwareIds")
    fun rawId(ctx: Context): String {
        Family.init(ctx)
        val id = try {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (_: Exception) {
            null
        }
        if (!id.isNullOrBlank() && id != "9774d56d682e549c") return id // 个别老系统所有设备都返回这个值
        return Family.get(KEY_DEVICE_FALLBACK) ?: UUID.randomUUID().toString().also { Family.put(KEY_DEVICE_FALLBACK, it) }
    }

    fun codeFor(rawId: String): String {
        val h = MessageDigest.getInstance("SHA-256").digest("tvos-device:$rawId".toByteArray())
        // 取前 50 位，按 5 位一组映射到 32 个字符
        var bits = 0L
        for (i in 0 until 7) bits = (bits shl 8) or (h[i].toLong() and 0xFF)
        bits = bits ushr 6
        val sb = StringBuilder()
        for (i in 9 downTo 0) sb.append(CODE_ALPHABET[((bits ushr (i * 5)) and 31).toInt()])
        return sb.toString()
    }

    fun pretty(code: String) = code.chunked(4).joinToString("-")

    // ---------------------------------------------------------------- 验证

    /** 仅供单元测试替换公钥 */
    var keyOverride: PublicKey? = null

    fun publicKey(): PublicKey? = keyOverride ?: publicKey(BuildConfig.LICENSE_PUBLIC_KEY)

    fun publicKey(b64: String): PublicKey? = if (b64.isBlank()) null else try {
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(b64.trim(), Base64.DEFAULT)))
    } catch (_: Exception) {
        null
    }

    /** 纯函数：验证证书签名、是否属于这台设备、是否过期 */
    fun verify(token: String?, key: PublicKey?, device: String, now: Long): Check {
        if (token.isNullOrBlank()) return Check.None
        if (key == null) return Check.Invalid("未配置公钥")
        val parts = token.trim().split(".")
        if (parts.size != 3 || parts[0] != PREFIX) return Check.Invalid("格式不对")
        val payload = try {
            b64url(parts[1])
        } catch (_: Exception) {
            return Check.Invalid("格式不对")
        }
        val ok = try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(key)
                update("${parts[0]}.${parts[1]}".toByteArray())
                verify(b64url(parts[2]))
            }
        } catch (_: Exception) {
            false
        }
        if (!ok) return Check.Invalid("签名无效")
        val info = try {
            val o = JSONObject(String(payload))
            if (o.optInt("v") != 1) return Check.Invalid("版本不支持")
            val f = o.optJSONArray("features")
            Info(
                device = o.getString("device"),
                plan = o.optString("plan", "family"),
                features = (0 until (f?.length() ?: 0)).map { f!!.getString(it) }.toSet(),
                issuedAt = o.optLong("iat"),
                expiresAt = o.getLong("exp"),
            )
        } catch (_: Exception) {
            return Check.Invalid("内容损坏")
        }
        if (info.device != device) return Check.Invalid("不是这台电视的证书")
        return if (info.active(now)) Check.Valid(info) else Check.Expired(info)
    }

    private fun b64url(s: String): ByteArray = Base64.decode(s, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    /**
     * 读取并验证本机证书。
     * 防回拨：记录"见过的最晚时间"，电视时间被往回调时以它为准。
     * 只在证书到期后 30 天以内记录——电视开机时钟偶尔会错跳到很多年以后，不能让它把会员永久判成过期。
     */
    fun check(ctx: Context): Check {
        Family.init(ctx)
        val now = System.currentTimeMillis()
        val c = verify(Family.get(KEY_TOKEN), publicKey(), deviceCode(ctx), now)
        val info = when (c) {
            is Check.Valid -> c.info
            is Check.Expired -> c.info
            else -> return c
        }
        val seen = Family.getLong(KEY_SEEN)
        if (now > seen + 3600_000L && now < info.expiresAt + 30 * 86400_000L) Family.put(KEY_SEEN, now.toString())
        return if (info.active(maxOf(now, seen))) Check.Valid(info) else Check.Expired(info)
    }

    /** 某个会员功能是否可用。没启用会员的开发版：一律可用 */
    fun has(ctx: Context, feature: String): Boolean {
        if (!enabled) return true
        val c = check(ctx) as? Check.Valid ?: return false
        return feature in c.info.features
    }

    /**
     * 接受一张新证书：必须属于本机、签名有效，并且签发时间比现有的新（续费、扣减、撤销都会重新签发）。
     * 返回是否已保存。
     */
    fun accept(ctx: Context, token: String): Boolean {
        val c = verify(token, publicKey(), deviceCode(ctx), System.currentTimeMillis())
        // 已过期的证书也接受：退款撤销时服务器会签一张更新、但很快到期的证书，用它替换掉原来的长期证书
        val info = when (c) {
            is Check.Valid -> c.info
            is Check.Expired -> c.info
            else -> return false
        }
        val cur = when (val old = check(ctx)) {
            is Check.Valid -> old.info
            is Check.Expired -> old.info
            else -> null
        }
        // 只认签发时间更新的证书：服务器每次续费、扣减、撤销都会重新签发，最新签发的就是准的。
        // 不能按"到期更晚"来判断，否则退款撤销后，电视里留着的旧长期证书会把会员"带回来"
        if (cur != null && cur.issuedAt >= info.issuedAt) return false
        Family.put(KEY_TOKEN, token.trim())
        return true
    }

    // ---------------------------------------------------------------- 在线获取

    /** 证书地址；没有配置时返回 null */
    fun url(ctx: Context): String? =
        BuildConfig.LICENSE_URL.takeIf { it.startsWith("https://") }?.let { it.trimEnd('/') + "/" + deviceCode(ctx) }

    /** 去服务器取一次本机证书（阻塞，请在后台线程调用）。返回是否拿到了新证书 */
    fun fetch(ctx: Context): Boolean {
        if (!enabled || !(Legal.accepted() || keyOverride != null)) return false // 没同意隐私政策：不上传本机编号
        val u = url(ctx) ?: return false
        Family.put(KEY_CHECKED, System.currentTimeMillis().toString())
        return try {
            val c = Net.open(URL(u))
            c.connectTimeout = 8000
            c.readTimeout = 8000
            c.instanceFollowRedirects = true
            try {
                if (c.responseCode != 200) return false
                val body = c.inputStream.use { it.readBytes() }
                if (body.size > 4096) return false
                accept(ctx, String(body))
            } finally {
                c.disconnect()
            }
        } catch (_: Exception) {
            false
        }
    }

    /** 后台定期续期：12 小时最多取一次（续费后不用家长任何操作就能生效） */
    fun maybeSync(ctx: Context) {
        if (!enabled) return
        Family.init(ctx)
        if (System.currentTimeMillis() - Family.getLong(KEY_CHECKED) < SYNC_INTERVAL_MS) return
        Family.put(KEY_CHECKED, System.currentTimeMillis().toString())
        Thread { fetch(ctx) }.start()
    }

    /** 开通链接（二维码内容）：配置了购买页时带上本机编号，否则就是本机编号本身 */
    fun buyLink(ctx: Context): String {
        val code = deviceCode(ctx)
        val tpl = BuildConfig.LICENSE_BUY_URL
        return if (tpl.isNotBlank()) tpl.replace("{code}", code) else "TVOS:$code"
    }
}
