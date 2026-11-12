package com.jianzhuomian.manager

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.jianzhuomian.core.*
import java.io.File
import java.util.concurrent.Executors

/**
 * 应用更新：检查新版本，下载、核对后安装桌面、每日一练和电视管家。
 * 普通模式下系统会逐个弹出确认；设备所有者模式下静默安装。电视管家自己最后装（装它时本页面会被关掉）。
 */
class UpdateActivity : TvActivity() {

    private lateinit var ui: SettingsList
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var manifest: Update.Manifest? = null
    private var state = "正在检查…"
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = SettingsList(this, "应用更新", "桌面、每日一练、电视管家\n一起更新\n\n返回键退出") { build() }
        setContentView(ui.view)
        ui.render()
        check()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    private fun installed(pkg: String): Int = try {
        @Suppress("DEPRECATION") packageManager.getPackageInfo(pkg, 0).versionCode
    } catch (_: PackageManager.NameNotFoundException) {
        -1
    }

    /** 清单里比已安装版本新的应用；电视管家排最后 */
    private fun pending(m: Update.Manifest) =
        m.apps.filter { installed(it.pkg) in 0 until m.versionCode }.sortedBy { it.pkg == packageName }

    private fun check() {
        busy = true
        io.execute {
            val m = Update.fetch()
            handler.post {
                busy = false
                manifest = m
                state = when {
                    m == null -> "检查失败，请确认电视已联网"
                    pending(m).isEmpty() -> "已是最新版本"
                    else -> "发现新版本 ${m.versionName}"
                }
                if (!isFinishing) ui.render()
            }
        }
    }

    private fun SettingsList.build() {
        val act = this@UpdateActivity
        header("版本")
        action("current", "当前版本", BuildConfig.VERSION_NAME) {}
        action("check", "检查更新", if (busy) "…" else state) { if (!busy) { state = "正在检查…"; render("check"); check() } }
        val m = manifest ?: return
        val todo = pending(m)
        if (todo.isEmpty()) return
        header("新版本 ${m.versionName}")
        if (m.notes.isNotBlank()) info(m.notes)
        action("install", "立即更新", if (busy) "请稍候…" else "${todo.size} 个应用 ▶",
            sub = if (Owner.isOwner(act)) "会自动完成" else "系统会逐个询问是否安装，请都选「安装」") { if (!busy) install(todo) }
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls())
            info("第一次更新时，系统会要求允许「电视管家」安装应用，请选择允许。")
    }

    private fun install(apps: List<Update.App>) {
        busy = true
        state = "正在下载…"
        ui.render("install")
        io.execute {
            val dir = File(cacheDir, "update").apply { deleteRecursively(); mkdirs() }
            var failed: String? = null
            val files = ArrayList<Pair<Update.App, File>>()
            for (a in apps) {
                val f = File(dir, a.pkg + ".apk")
                if (!Update.download(a, f)) { failed = "下载失败，请稍后再试"; break }
                if (!Apk.sameSigner(this, f, a.pkg)) { f.delete(); failed = "安装包校验没通过，已取消更新"; break }
                files += a to f
            }
            if (failed == null) for ((a, f) in files) {
                if (!Apk.install(this, f, a.pkg)) { failed = "无法开始安装"; break }
            }
            handler.post {
                busy = false
                state = failed ?: "已开始安装"
                if (failed != null) Toast.makeText(this, failed, Toast.LENGTH_LONG).show()
                if (!isFinishing) ui.render("install")
            }
        }
    }
}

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
            PackageInstaller.STATUS_SUCCESS -> Toast.makeText(ctx, "更新完成", Toast.LENGTH_SHORT).show()
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                Toast.makeText(ctx, "更新没有完成 $msg", Toast.LENGTH_LONG).show()
            }
        }
    }
}
