package com.jianzhuomian.core

import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.KeyStore
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateFactory
import java.security.cert.CertificateNotYetValidException
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * 所有联网请求都从这里打开连接。
 *
 * 为什么不直接 openConnection()：我们的服务器用 Let's Encrypt 证书，它的根证书（ISRG Root X1/X2）
 * 安卓 7.1 以前的系统里没有。2024 年以后 Let's Encrypt 不再提供老系统能认的交叉签名，
 * 所以安卓 5～7 的电视会报"连不上服务器"。这里把这两个根证书内置进应用，和系统证书一起信任。
 * 只是多信任两个公开的根证书，证书校验本身（域名、有效期、签名）一点没放松。
 */
object Net {
    // 来源：letsencrypt.org/certificates，SHA-256 指纹
    // X1 96:BC:EC:06:26:49:76:F3:74:60:77:9A:CF:28:C5:A7:CF:E8:A3:C0:AA:E1:1A:8F:FC:EE:05:C0:BD:DF:08:C6
    // X2 69:72:9B:8E:15:A8:6E:FC:17:7A:57:AF:B7:17:1D:FC:64:AD:D2:8C:2F:CA:8C:F1:50:7E:34:45:3C:CB:14:70
    private const val ISRG_ROOT_X1 = """
-----BEGIN CERTIFICATE-----
MIIFazCCA1OgAwIBAgIRAIIQz7DSQONZRGPgu2OCiwAwDQYJKoZIhvcNAQELBQAw
TzELMAkGA1UEBhMCVVMxKTAnBgNVBAoTIEludGVybmV0IFNlY3VyaXR5IFJlc2Vh
cmNoIEdyb3VwMRUwEwYDVQQDEwxJU1JHIFJvb3QgWDEwHhcNMTUwNjA0MTEwNDM4
WhcNMzUwNjA0MTEwNDM4WjBPMQswCQYDVQQGEwJVUzEpMCcGA1UEChMgSW50ZXJu
ZXQgU2VjdXJpdHkgUmVzZWFyY2ggR3JvdXAxFTATBgNVBAMTDElTUkcgUm9vdCBY
MTCCAiIwDQYJKoZIhvcNAQEBBQADggIPADCCAgoCggIBAK3oJHP0FDfzm54rVygc
h77ct984kIxuPOZXoHj3dcKi/vVqbvYATyjb3miGbESTtrFj/RQSa78f0uoxmyF+
0TM8ukj13Xnfs7j/EvEhmkvBioZxaUpmZmyPfjxwv60pIgbz5MDmgK7iS4+3mX6U
A5/TR5d8mUgjU+g4rk8Kb4Mu0UlXjIB0ttov0DiNewNwIRt18jA8+o+u3dpjq+sW
T8KOEUt+zwvo/7V3LvSye0rgTBIlDHCNAymg4VMk7BPZ7hm/ELNKjD+Jo2FR3qyH
B5T0Y3HsLuJvW5iB4YlcNHlsdu87kGJ55tukmi8mxdAQ4Q7e2RCOFvu396j3x+UC
B5iPNgiV5+I3lg02dZ77DnKxHZu8A/lJBdiB3QW0KtZB6awBdpUKD9jf1b0SHzUv
KBds0pjBqAlkd25HN7rOrFleaJ1/ctaJxQZBKT5ZPt0m9STJEadao0xAH0ahmbWn
OlFuhjuefXKnEgV4We0+UXgVCwOPjdAvBbI+e0ocS3MFEvzG6uBQE3xDk3SzynTn
jh8BCNAw1FtxNrQHusEwMFxIt4I7mKZ9YIqioymCzLq9gwQbooMDQaHWBfEbwrbw
qHyGO0aoSCqI3Haadr8faqU9GY/rOPNk3sgrDQoo//fb4hVC1CLQJ13hef4Y53CI
rU7m2Ys6xt0nUW7/vGT1M0NPAgMBAAGjQjBAMA4GA1UdDwEB/wQEAwIBBjAPBgNV
HRMBAf8EBTADAQH/MB0GA1UdDgQWBBR5tFnme7bl5AFzgAiIyBpY9umbbjANBgkq
hkiG9w0BAQsFAAOCAgEAVR9YqbyyqFDQDLHYGmkgJykIrGF1XIpu+ILlaS/V9lZL
ubhzEFnTIZd+50xx+7LSYK05qAvqFyFWhfFQDlnrzuBZ6brJFe+GnY+EgPbk6ZGQ
3BebYhtF8GaV0nxvwuo77x/Py9auJ/GpsMiu/X1+mvoiBOv/2X/qkSsisRcOj/KK
NFtY2PwByVS5uCbMiogziUwthDyC3+6WVwW6LLv3xLfHTjuCvjHIInNzktHCgKQ5
ORAzI4JMPJ+GslWYHb4phowim57iaztXOoJwTdwJx4nLCgdNbOhdjsnvzqvHu7Ur
TkXWStAmzOVyyghqpZXjFaH3pO3JLF+l+/+sKAIuvtd7u+Nxe5AW0wdeRlN8NwdC
jNPElpzVmbUq4JUagEiuTDkHzsxHpFKVK7q4+63SM1N95R1NbdWhscdCb+ZAJzVc
oyi3B43njTOQ5yOf+1CceWxG1bQVs5ZufpsMljq4Ui0/1lvh+wjChP4kqKOJ2qxq
4RgqsahDYVvTH9w7jXbyLeiNdd8XM2w9U/t7y0Ff/9yi0GE44Za4rF2LN9d11TPA
mRGunUHBcnWEvgJBQl9nJEiU0Zsnvgc/ubhPgXRR4Xq37Z0j4r7g1SgEEzwxA57d
emyPxgcYxn/eR44/KJ4EBs+lVDR3veyJm+kXQ99b21/+jh5Xos1AnX5iItreGCc=
-----END CERTIFICATE-----
"""

    private const val ISRG_ROOT_X2 = """
-----BEGIN CERTIFICATE-----
MIICGzCCAaGgAwIBAgIQQdKd0XLq7qeAwSxs6S+HUjAKBggqhkjOPQQDAzBPMQsw
CQYDVQQGEwJVUzEpMCcGA1UEChMgSW50ZXJuZXQgU2VjdXJpdHkgUmVzZWFyY2gg
R3JvdXAxFTATBgNVBAMTDElTUkcgUm9vdCBYMjAeFw0yMDA5MDQwMDAwMDBaFw00
MDA5MTcxNjAwMDBaME8xCzAJBgNVBAYTAlVTMSkwJwYDVQQKEyBJbnRlcm5ldCBT
ZWN1cml0eSBSZXNlYXJjaCBHcm91cDEVMBMGA1UEAxMMSVNSRyBSb290IFgyMHYw
EAYHKoZIzj0CAQYFK4EEACIDYgAEzZvVn4CDCuwJSvMWSj5cz3es3mcFDR0HttwW
+1qLFNvicWDEukWVEYmO6gbf9yoWHKS5xcUy4APgHoIYOIvXRdgKam7mAHf7AlF9
ItgKbppbd9/w+kHsOdx1ymgHDB/qo0IwQDAOBgNVHQ8BAf8EBAMCAQYwDwYDVR0T
AQH/BAUwAwEB/zAdBgNVHQ4EFgQUfEKWrt5LSDv6kviejM9ti6lyN5UwCgYIKoZI
zj0EAwMDaAAwZQIwe3lORlCEwkSHRhtFcP9Ymd70/aTSVaYgLXTWNLxBo1BfASdW
tL4ndQavEi51mI38AjEAi/V3bNTIZargCyzuFJ0nN6T5U6VR5CmD1/iQMVtCnwr1
/q4AaOeMSQ+2b1tbFfLn
-----END CERTIFICATE-----
"""

    /** 系统证书 + 内置的两个根证书；出任何问题就退回系统默认 */
    private val factory: SSLSocketFactory? by lazy {
        try {
            val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
            // 系统自带的根证书
            val sys = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }
            var n = 0
            sys.trustManagers.filterIsInstance<X509TrustManager>().forEach { tm ->
                tm.acceptedIssuers.forEach { ks.setCertificateEntry("sys${n++}", it) }
            }
            val cf = CertificateFactory.getInstance("X.509")
            for ((i, pem) in listOf(ISRG_ROOT_X1, ISRG_ROOT_X2).withIndex()) {
                ks.setCertificateEntry("isrg$i", cf.generateCertificate(ByteArrayInputStream(pem.trim().toByteArray())))
            }
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }
            SSLContext.getInstance("TLS").apply { init(null, tmf.trustManagers, null) }.socketFactory
        } catch (_: Throwable) {
            null
        }
    }

    fun open(url: URL): HttpURLConnection {
        val c = url.openConnection() as HttpURLConnection
        if (c is HttpsURLConnection) factory?.let { c.sslSocketFactory = it }
        return c
    }

    fun open(url: String): HttpURLConnection = open(URL(url))

    // ---------------------------------------------------------------- 网络诊断

    class Step(val name: String, val ok: Boolean, val detail: String)

    /**
     * 一步一步检查到服务器的连接，告诉家长卡在哪一步（阻塞，请在后台线程调用）。
     * 域名解析 → 能不能连上 → 加密连接（证书、时间） → 服务器是否正常
     */
    fun diagnose(base: String): List<Step> {
        val out = ArrayList<Step>()
        val url = try {
            URL(base.trimEnd('/') + "/healthz")
        } catch (_: Exception) {
            out += Step("服务器地址", false, "地址格式不对：$base"); return out
        }
        val host = url.host
        val port = if (url.port > 0) url.port else url.defaultPort
        val ip = try {
            InetAddress.getByName(host).hostAddress
        } catch (_: UnknownHostException) {
            out += Step("域名解析", false, "找不到 $host。电视可能没联网，或者路由器的 DNS 有问题")
            return out
        }
        out += Step("域名解析", true, "$host → $ip")
        try {
            Socket().use { it.connect(InetSocketAddress(ip, port), 6000) }
            out += Step("网络连通", true, "能连上服务器")
        } catch (e: Exception) {
            out += Step("网络连通", false, if (e is SocketTimeoutException) "连接超时：网络不通，或者被防火墙拦住了" else "连不上：${e.javaClass.simpleName}")
            return out
        }
        try {
            val c = open(url)
            c.connectTimeout = 8000; c.readTimeout = 8000
            val code = c.responseCode
            c.disconnect()
            out += Step("加密连接", true, "证书正常")
            out += Step("服务器", code == 200, if (code == 200) "正常" else "服务器返回 $code")
        } catch (e: SSLHandshakeException) {
            out += Step("加密连接", false, tlsReason(e))
        } catch (e: Exception) {
            out += Step("加密连接", false, "${e.javaClass.simpleName}: ${e.message ?: ""}".take(120))
        }
        return out
    }

    private fun tlsReason(e: Throwable): String {
        var t: Throwable? = e
        while (t != null) {
            if (t is CertificateExpiredException || t is CertificateNotYetValidException)
                return "电视的日期时间不对，证书被判成无效。请在电视设置里打开「自动同步网络时间」"
            t = t.cause
        }
        val msg = generateSequence(e as Throwable) { it.cause }.mapNotNull { it.message }.joinToString(" / ")
        return when {
            "Trust anchor" in msg || "not trusted" in msg -> "系统不信任服务器证书（安卓版本太老）。请升级到最新版简桌面"
            else -> "加密连接失败：" + msg.take(120)
        }
    }

    /** 测试用：内置的根证书能正确解析 */
    fun bundledRoots(): List<X509Certificate> {
        val cf = CertificateFactory.getInstance("X.509")
        return listOf(ISRG_ROOT_X1, ISRG_ROOT_X2).map { cf.generateCertificate(ByteArrayInputStream(it.trim().toByteArray())) as X509Certificate }
    }
}
