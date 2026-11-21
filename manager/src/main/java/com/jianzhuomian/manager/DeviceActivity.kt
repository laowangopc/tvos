package com.jianzhuomian.manager

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import com.jianzhuomian.core.*
import com.jianzhuomian.manager.BuildConfig
import java.io.File

/**
 * 设备检测：一屏看清这台电视的信息、哪些能力已就绪，并给出按型号匹配的分步指引。
 * 适配方案来自 [DeviceProfile]（可在线更新），未收录的型号用通用指引，并可导出设备信息。
 */
class DeviceActivity : TvActivity() {
    private var diagnosing = false

    /** 网络诊断：一步步检查到服务器的连接，把结果用大白话列出来 */
    private fun diagnose() {
        val base = Remote.base ?: return
        if (diagnosing) return
        diagnosing = true
        ui.render("netdiag")
        Thread {
            val steps = try {
                Net.diagnose(base)
            } catch (e: Exception) {
                listOf(Net.Step("检查", false, e.toString().take(120)))
            }
            val now = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date())
            val text = steps.joinToString("\n") { (if (it.ok) "✓ " else "✗ ") + it.name + "：" + it.detail } +
                "\n\n电视时间：$now\n安卓版本：${Build.VERSION.RELEASE}" +
                (if (!Legal.accepted()) "\n\n注意：还没有同意隐私政策，联网功能不会工作。在「关于与帮助」里同意。" else "") +
                (if (steps.all { it.ok }) "\n\n连接正常。" else "\n\n可以把这一页拍照发给客服。")
            runOnUiThread {
                diagnosing = false
                if (isFinishing) return@runOnUiThread
                ui.render("netdiag")
                Ui.info(this, "网络诊断", text)
            }
        }.start()
    }


    companion object {
        /** 从设置向导跳过来：打开后直接开始「一键开启」 */
        const val EXTRA_AUTO_ONECLICK = "auto_oneclick"
    }

    private lateinit var ui: SettingsList
    private lateinit var info: Device.Info
    private var caps: Device.Capabilities? = null
    private var profile: DeviceProfile.Profile? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        info = Device.info(this)
        ui = SettingsList(this, "设备检测", "这台电视的适配情况 · OK 查看指引", R.drawable.hero_device) { build() }
        setContentView(ui.view)
        refresh()
        if (intent.getBooleanExtra(EXTRA_AUTO_ONECLICK, false)) {
            intent.removeExtra(EXTRA_AUTO_ONECLICK)
            oneClick()
        }
    }

    private fun oneClick() = OneClick.run(this, "一键开启", "会自动打开：在其他应用上层显示、无障碍守护、设为默认桌面、后台白名单。",
        { LocalAdb.setupBasics(it) }) { refresh() }

    override fun onResume() {
        super.onResume()
        if (::ui.isInitialized) refresh() // 从系统设置返回后刷新能力状态
    }

    private fun refresh() {
        // 检测要查询系统里的应用和设置，放到后台做，界面先显示出来
        Thread {
            val c = try { Device.capabilities(this) } catch (_: Exception) { null }
            val p = try { DeviceProfile.match(this, info) } catch (_: Exception) { null }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (c != null) caps = c
                profile = p
                ui.render()
            }
        }.start()
    }

    private fun steps(key: String): List<String> =
        profile?.steps?.get(key) ?: DeviceProfile.match(this, info)?.steps?.get(key) ?: emptyList()

    /** 一条能力：已就绪只展示；未就绪点开给指引（优先跳系统设置，否则显示步骤） */
    private fun SettingsList.cap(key: String, label: String, ok: Boolean, stepKey: String, jump: (() -> Boolean)? = null) {
        action("cap_$key", label, if (ok) "✓ 已就绪" else "待处理 ▶") {
            if (ok) {
                guide(label, stepKey); return@action
            }
            if (jump != null && jump()) return@action
            guide(label, stepKey)
        }
    }

    private fun guide(title: String, stepKey: String) {
        val s = steps(stepKey)
        val body = if (s.isEmpty()) "暂无针对本机型的指引。" else s.joinToString("\n\n")
        Ui.info(this, title, body)
    }

    private fun SettingsList.build() {
        val c = caps ?: run { header("这台电视"); info("正在检测…"); return }
        val p = profile

        header("这台电视")
        info("${info.brand} ${info.model}".trim() + " · 安卓 ${info.androidRelease}")
        action("profile", "这台电视的设置指引", (p?.name ?: "通用") + " ▶") {
            Ui.info(this@DeviceActivity, p?.name ?: "未收录型号",
                (p?.notes?.ifBlank { null } ?: "还没有为这个型号收录专门的适配方案，正在使用通用指引。") +
                    (p?.knownIssues?.takeIf { it.isNotEmpty() }?.joinToString("\n• ", "\n\n已知问题：\n• ") ?: ""))
        }
        if (Remote.configured) action("netdiag", "网络诊断", if (diagnosing) "检查中…" else "▶",
            sub = "页面提示「连不上服务器」时，用它找出卡在哪一步") { diagnose() }
        if (!info.isTv) info("提示：本机未报告「电视模式」，若是手机/平板，部分电视特性可能不适用。")
        if (info.lowEnd || p?.forceLowEnd == true)
            info("检测到低配设备：已自动降低动效帧率，桌面默认使用静态壁纸。如果仍觉得卡，可在桌面设置里把壁纸换成「纯色」。")

        header("关键能力")
        cap("home", "简桌面为默认桌面", c.isDefaultHome, "home") {
            try {
                startActivity(Intent(Settings.ACTION_HOME_SETTINGS)); true
            } catch (_: Exception) {
                false
            }
        }
        cap("overlay", "在其他应用上层显示（看视频也能弹题）", c.hasOverlay, "overlay") {
            if (Build.VERSION.SDK_INT < 23) return@cap false
            for (i in listOf(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${Peers.QUIZ}")),
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
            )) {
                try {
                    startActivity(i); return@cap true
                } catch (_: Exception) {
                }
            }
            false
        }
        cap("accessibility", "无障碍守护（防锁桌面、防后台清理）", c.accessibilityOn, "accessibility") {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); true
            } catch (_: Exception) {
                false
            }
        }
        if (!c.hasOverlay || !c.accessibilityOn || !c.isDefaultHome) action("oneclick", "一键开启（不需要电脑）", "▶",
            sub = "自动打开悬浮窗、无障碍守护、默认桌面、后台白名单") {
            oneClick()
        }
        // 白名单没有统一的系统接口，查不到是否已加入：直接给本机型的操作步骤，让家长自己确认
        action("cap_whitelist", "加入后台 / 自启动白名单", "请手动确认 ▶",
            sub = "防止答题守护被系统清理") { guide("加入后台 / 自启动白名单", "whitelist") }
        action("owner", "高级管理模式（可选，最强）", if (c.isDeviceOwner) "✓ 已开启 ▶" else "未开启 ▶") {
            Ui.info(this@DeviceActivity, "高级管理模式",
                "开启后可免确认卸载、隐藏预装应用、强制锁定默认桌面。在「电视管家」主页按说明开启。")
        }

        header("安装与应用")
        info((if (c.launcherInstalled) "✓" else "—") + " 简桌面    " +
            (if (c.quizInstalled) "✓" else "—") + " 每日一练    " +
            (if (c.managerInstalled) "✓" else "—") + " 电视管家")
        action("market", "应用市场", if (c.hasAppMarket) "✓ 已安装 ▶" else "未安装 ▶") {
            guide("安装应用市场", "install")
        }

        header("维护")
        action("report", "设备信息", "发给客服 ▶", sub = "遇到问题时，把这一页拍照发给客服") { exportReport() }
    }

    private fun exportReport() {
        val text = Device.report(this)
        val f = try {
            File(getExternalFilesDir(null) ?: filesDir, "device-report.txt").apply { writeText(text, Charsets.UTF_8) }
        } catch (_: Exception) {
            null
        }
        val where = if (f != null)
            "\n\n可以把这一页拍照发给客服。" else ""
        Ui.info(this, "设备信息", text + where)
    }

    private fun updateProfiles() {
        val url = BuildConfig.PROFILES_URL
        if (url.isBlank()) {
            Ui.info(this, "更新适配档案", "还没有配置档案地址。\n\n它和题库共用一个来源，配置好题库地址后即可一起更新。")
            return
        }
        Toast.makeText(this, "正在更新适配档案…", Toast.LENGTH_SHORT).show()
        Thread {
            val ok = DeviceProfile.sync(this, url)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                refresh()
                Ui.info(this, if (ok) "已更新" else "更新失败",
                    if (ok) "适配档案已更新，匹配结果：${profile?.name ?: "通用指引"}"
                    else "没能获取到档案，继续使用内置档案。请检查网络和地址。")
            }
        }.start()
    }
}
