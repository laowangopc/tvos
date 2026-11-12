package com.jianzhuomian.core

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.widget.Toast
import java.io.File

/** 安装我们自己的应用：自动升级（电视管家）和首次设置向导（桌面）共用 */
object Apk {
    /** APK 的包名和签名必须和已安装的同名应用（或本应用）完全一致 */
    @Suppress("DEPRECATION")
    fun sameSigner(ctx: Context, apk: File, expectPkg: String): Boolean = try {
        val pm = ctx.packageManager
        val info = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNATURES)
        val mine = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES).signatures
        val theirs = info?.signatures
        info?.packageName == expectPkg && !mine.isNullOrEmpty() && !theirs.isNullOrEmpty() &&
            mine.map { it.toCharsString() }.toSet() == theirs.map { it.toCharsString() }.toSet()
    } catch (_: Exception) {
        false
    }

    /**
     * 在 U 盘（以及本机存储）里找我们的安装包：根目录、「简桌面」「jianzhuomian」「Download」文件夹下的 <name>.apk。
     * 找到且签名和本应用一致才返回。
     */
    fun findOnStorage(ctx: Context, name: String, pkg: String): File? {
        val roots = ArrayList<File>()
        try {
            File("/storage").listFiles()?.filter { it.isDirectory && it.name != "self" }?.let { roots += it }
            @Suppress("DEPRECATION") roots += Environment.getExternalStorageDirectory()
            File("/mnt/usb").listFiles()?.filter { it.isDirectory }?.let { roots += it }
            File("/mnt/media_rw").listFiles()?.filter { it.isDirectory }?.let { roots += it }
        } catch (_: Exception) {
        }
        for (r in roots) for (sub in listOf("简桌面", "jianzhuomian", "", "Download")) {
            val f = File(if (sub.isEmpty()) r else File(r, sub), "$name.apk")
            try {
                if (f.isFile && f.canRead() && sameSigner(ctx, f, pkg)) return f
            } catch (_: Exception) {
            }
        }
        return null
    }

    /** 用系统的安装会话安装（不需要文件共享权限）。结果由 [InstallReceiver] 接收 */
    fun install(ctx: Context, apk: File, pkg: String): Boolean = try {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(pkg) }
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallReceiver::class.java).putExtra("pkg", pkg), flags)
            s.commit(pi.intentSender)
        }
        true
    } catch (_: Exception) {
        false
    }
}

/** 接收安装结果。普通模式下系统要求用户确认，这里负责把确认界面弹出来 */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Toast.makeText(ctx, "安装完成", Toast.LENGTH_SHORT).show()
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                Toast.makeText(ctx, "安装没有完成 $msg", Toast.LENGTH_LONG).show()
            }
        }
    }
}
