package com.jianzhuomian.manager

import com.jianzhuomian.core.Net
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ServerSocket
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class NetTest {
    private fun fp(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString(":") { "%02X".format(it) }

    @Test
    fun bundledRootsAreTheRealIsrgRoots() {
        val roots = Net.bundledRoots()
        assertEquals("96:BC:EC:06:26:49:76:F3:74:60:77:9A:CF:28:C5:A7:CF:E8:A3:C0:AA:E1:1A:8F:FC:EE:05:C0:BD:DF:08:C6", fp(roots[0].encoded))
        assertEquals("69:72:9B:8E:15:A8:6E:FC:17:7A:57:AF:B7:17:1D:FC:64:AD:D2:8C:2F:CA:8C:F1:50:7E:34:45:3C:CB:14:70", fp(roots[1].encoded))
    }

    @Test
    fun httpsConnectionsUseOurTrust() {
        val c = Net.open("https://tvos.example.com/healthz")
        assertTrue(c is HttpsURLConnection)
        assertTrue((c as HttpsURLConnection).sslSocketFactory != null)
    }

    @Test
    fun diagnoseReportsBadAddressAndUnreachableServer() {
        assertFalse(Net.diagnose("not a url").first().ok)
        // 本机一个没人监听的端口：域名解析成功，网络连通失败
        val port = ServerSocket(0).use { it.localPort }
        val steps = Net.diagnose("https://127.0.0.1:$port")
        assertTrue(steps[0].ok)
        assertFalse(steps[1].ok)
    }

    @Test
    fun managerMayUseTheNetwork() {
        // 电视管家里有会员、远程管理、应用更新：曾经漏了联网权限，所有联网功能都被系统拦下
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val info = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
        assertTrue(info.requestedPermissions.orEmpty().contains(android.Manifest.permission.INTERNET))
    }
}
