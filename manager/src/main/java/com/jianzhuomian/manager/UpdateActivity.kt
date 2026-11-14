package com.jianzhuomian.manager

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
