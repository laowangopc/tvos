package com.jianzhuomian.manager

import android.util.Base64
import com.jianzhuomian.core.Family
import com.jianzhuomian.core.License
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LicenseTest {

    // 由 tools/license.py 签发的样本（测试专用密钥，私钥未保存），用来保证 Python 签发、Kotlin 验证两边格式一致
    private val pyKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEqtH2SgD776856FvwdovFCyUa5eXp9FQk7ASB42knakt9HWhK3momsqhkijB+IhmUMaCYtqpmwEjCZFIO0ysFww=="
    private val pyToken = "TVOS1.eyJ2IjoxLCJkZXZpY2UiOiJBQkNERUZHSEpLIiwicGxhbiI6ImZhbWlseSIsImZlYXR1cmVzIjpbInJlbW90ZSIsInJlcG9ydCIsInRleHRib29rIiwibXVsdGlfY2hpbGQiXSwiaWF0IjoxNzkzOTMxODIwNzQyLCJleHAiOjE4MjgwNTk4MjA2Njl9.MEYCIQCWzE5XxIdHi0e6rwYZMchXabgt_6TWaYiMTcJHZINuYQIhAIfgpqBbrxvEIQbnilCY6XAZ1qLTHje_AOpIZ8M9i08j"
    private val pyIat = 1793931820742L
    private val pyExp = 1828059820669L

    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var keys: KeyPair

    @Before
    fun setUp() {
        Family.init(app)
        keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        License.keyOverride = keys.public
    }

    @After
    fun tearDown() {
        License.keyOverride = null
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun issue(device: String, iat: Long, exp: Long, features: List<String> = listOf("remote"), plan: String = "family"): String {
        val payload = JSONObject().put("v", 1).put("device", device).put("plan", plan)
            .put("features", JSONArray(features)).put("iat", iat).put("exp", exp)
        val head = "TVOS1." + b64(payload.toString().toByteArray())
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(keys.private); update(head.toByteArray()); sign() }
        return "$head.${b64(sig)}"
    }

    @Test
    fun pythonIssuedTokenVerifies() {
        val key = License.publicKey(pyKey)
        val c = License.verify(pyToken, key, "ABCDEFGHJK", pyIat + 1000)
        assertTrue(c is License.Check.Valid)
        val info = (c as License.Check.Valid).info
        assertEquals(pyExp, info.expiresAt)
        assertTrue("remote" in info.features)
        assertTrue(License.verify(pyToken, key, "ABCDEFGHJK", pyExp + 1) is License.Check.Expired)
        assertTrue(License.verify(pyToken, key, "ZZZZZZZZZZ", pyIat + 1000) is License.Check.Invalid)
    }

    @Test
    fun tamperedOrForeignTokensAreRejected() {
        val key = License.publicKey(pyKey)
        // 把到期时间改大，签名就对不上了
        val parts = pyToken.split(".")
        val forged = JSONObject(String(Base64.decode(parts[1], Base64.URL_SAFE))).put("exp", Long.MAX_VALUE)
        val tampered = "${parts[0]}.${b64(forged.toString().toByteArray())}.${parts[2]}"
        assertTrue(License.verify(tampered, key, "ABCDEFGHJK", pyIat) is License.Check.Invalid)
        // 别人的密钥签的证书
        assertTrue(License.verify(issue("ABCDEFGHJK", pyIat, pyExp), key, "ABCDEFGHJK", pyIat) is License.Check.Invalid)
        assertTrue(License.verify("garbage", key, "ABCDEFGHJK", pyIat) is License.Check.Invalid)
        assertTrue(License.verify(null, key, "ABCDEFGHJK", pyIat) is License.Check.None)
    }

    @Test
    fun deviceCodeMatchesPython() {
        assertEquals("NEZDS977RZ", License.codeFor("a1b2c3d4e5f60718"))
        val code = License.deviceCode(app)
        assertEquals(10, code.length)
        assertEquals(code, License.deviceCode(app)) // 稳定
        assertEquals("NEZD-S977-RZ", License.pretty("NEZDS977RZ"))
    }

    @Test
    fun acceptKeepsNewestAndUnlocksFeatures() {
        val dev = License.deviceCode(app)
        val now = System.currentTimeMillis()
        Family.put(License.KEY_TOKEN, "")
        assertFalse(License.has(app, "remote"))

        val year = issue(dev, now, now + 365 * 86400_000L)
        assertTrue(License.accept(app, year))
        assertTrue(License.has(app, "remote"))
        assertFalse(License.has(app, "report"))

        // 旧证书不能覆盖新证书
        val month = issue(dev, now - 1000, now + 30 * 86400_000L)
        assertFalse(License.accept(app, month))
        // 别的电视的证书不接受
        assertFalse(License.accept(app, issue("ZZZZZZZZZZ", now, now + 400 * 86400_000L)))
        // 续费后的新证书接受
        assertTrue(License.accept(app, issue(dev, now + 1000, now + 730 * 86400_000L)))
    }

    @Test
    fun rollingClockBackDoesNotExtendMembership() {
        val dev = License.deviceCode(app)
        val now = System.currentTimeMillis()
        // 证书一周前就过期了；电视曾经见过"现在"这个时间
        Family.put(License.KEY_TOKEN, issue(dev, now - 40 * 86400_000L, now - 7 * 86400_000L))
        Family.put("license_seen", now.toString())
        assertTrue(License.check(app) is License.Check.Expired)
        // 未来时间的污染：比到期晚很多的"见过时间"会被忽略记录，不影响有效证书
        Family.put(License.KEY_TOKEN, issue(dev, now, now + 30 * 86400_000L))
        Family.put("license_seen", "0")
        assertTrue(License.check(app) is License.Check.Valid)
    }

    @Test
    fun refundAndRevokeReplaceLongerCertificate() {
        val code = License.deviceCode(app)
        val now = System.currentTimeMillis()
        Family.put(License.KEY_TOKEN, "")
        assertTrue(License.accept(app, issue(code, now - 60_000, now + 365 * 86400_000L)))
        assertTrue(License.isMember(app))
        // 退款扣减：签发时间更新、到期更早的证书也要替换旧证书
        assertTrue(License.accept(app, issue(code, now, now + 30 * 86400_000L)))
        assertEquals(now + 30 * 86400_000L, (License.check(app) as License.Check.Valid).info.expiresAt)
        // 全部撤销：没有权益的证书，马上不是会员
        assertTrue(License.accept(app, issue(code, now + 1000, now + 3600_000L, emptyList(), plan = "revoked")))
        assertFalse(License.isMember(app))
        assertFalse(License.has(app, "remote"))
        // 已经过期的撤销证书也接受（电视离线很久才取到）
        Family.put(License.KEY_TOKEN, "")
        assertTrue(License.accept(app, issue(code, now - 60_000, now + 365 * 86400_000L)))
        assertTrue(License.accept(app, issue(code, now, now - 1000, emptyList(), plan = "revoked")))
        assertFalse(License.isMember(app))
        // 更早签发的旧证书不能把会员"带回来"
        assertFalse(License.accept(app, issue(code, now - 120_000, now + 365 * 86400_000L)))
        assertFalse(License.isMember(app))
    }
}
