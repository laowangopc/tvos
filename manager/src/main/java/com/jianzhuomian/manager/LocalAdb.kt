package com.jianzhuomian.manager

import android.content.Context
import com.jianzhuomian.core.Peers
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 不用电脑的「一键开启」：电视管家连接电视自己的调试服务（127.0.0.1:5555），
 * 代替家长在电脑上敲 adb 命令。
 *
 * 前提：电视「开发者选项」里打开了「网络调试 / ADB 调试」。第一次连接时电视会弹出
 * 「是否允许调试」，选「始终允许」。只连本机，不连接任何外部设备。
 */
object LocalAdb {
    private const val HOST = "127.0.0.1"
    private const val PORT = 5555

    class Step(val name: String, val ok: Boolean, val detail: String = "")

    /** 电视的网络调试有没有打开（能不能连上本机 5555 端口） */
    fun reachable(): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(HOST, PORT), 1500) }
        true
    } catch (_: Exception) {
        false
    }

    /** 本应用自己的调试密钥（第一次用时生成，只存在本机） */
    private fun keys(ctx: Context): AdbKeyPair {
        val priv = File(ctx.filesDir, "adbkey")
        val pub = File(ctx.filesDir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) AdbKeyPair.generate(priv, pub)
        return AdbKeyPair.read(priv, pub)
    }

    /** 连接本机调试服务（阻塞：第一次会等家长在电视上点「允许」） */
    private fun <T> withAdb(ctx: Context, block: (Dadb) -> T): T =
        Dadb.create(HOST, PORT, keys(ctx)).use(block)

    private fun Dadb.sh(cmd: String): Pair<Int, String> {
        val r = shell(cmd)
        return r.exitCode to r.allOutput.trim()
    }

    /** 和电脑上的配置脚本做同样的事：悬浮窗、无障碍守护、默认桌面、后台白名单 */
    fun setupBasics(ctx: Context): List<Step> = try {
        withAdb(ctx) { adb ->
            val out = ArrayList<Step>()
            val (c1, o1) = adb.sh("appops set ${Peers.QUIZ} SYSTEM_ALERT_WINDOW allow")
            out += Step("在其他应用上层显示", c1 == 0, o1)
            // 简桌面也要：开机广播里把自己叫到前台（安卓 10 起后台弹界面需要这个权限）。失败不影响别的
            adb.sh("appops set ${Peers.LAUNCHER} SYSTEM_ALERT_WINDOW allow")

            val guard = "${Peers.LAUNCHER}/${Peers.LAUNCHER}.GuardAccessibilityService"
            val cur = adb.sh("settings get secure enabled_accessibility_services").second
            val list = cur.split(':').map { it.trim() }.filter { it.isNotEmpty() && it != "null" }
            val ok2 = if (list.any { it.startsWith(Peers.LAUNCHER) }) true else {
                val (c, _) = adb.sh("settings put secure enabled_accessibility_services '${(list + guard).joinToString(":")}'")
                adb.sh("settings put secure accessibility_enabled 1")
                c == 0
            }
            out += Step("无障碍守护", ok2)

            val (c3, o3) = adb.sh("cmd package set-home-activity ${Peers.LAUNCHER}/.HomeActivity")
            out += Step("设为默认桌面", c3 == 0 && !o3.contains("Error", true), if (c3 == 0) "" else "这台电视不支持，按主页键时手动选「简桌面」")

            // 系统通用的后台限制：省电白名单、允许后台运行、待机分组设为常用（只装了的应用）
            var wl = true
            for (p in Peers.ALL.filter { Peers.installed(ctx, it) }) {
                if (adb.sh("dumpsys deviceidle whitelist +$p").first != 0) wl = false
                adb.sh("cmd appops set $p RUN_IN_BACKGROUND allow")
                adb.sh("cmd appops set $p RUN_ANY_IN_BACKGROUND allow")
                adb.sh("am set-standby-bucket $p active")
            }
            out += Step("后台运行和省电白名单", wl, "品牌自带的「自启动管理」没有公开的设置方法，需要的话在电视设置里手动确认（开着无障碍守护时一般不需要）")
            out
        }
    } catch (e: Throwable) {
        listOf(Step("连接电视的调试服务", false, friendly(e)))
    }

    /** 开启设备所有者模式 */
    fun setDeviceOwner(ctx: Context): Step = try {
        withAdb(ctx) { adb ->
            val (_, o) = adb.sh("dpm set-device-owner ${ctx.packageName}/.AdminReceiver")
            when {
                o.contains("Success", true) -> Step("高级管理模式", true)
                o.contains("accounts", true) -> Step("高级管理模式", false,
                    "电视上还登录着账号。请先在电视「设置 → 账号」里退出所有账号，再试一次")
                o.contains("already", true) -> Step("高级管理模式", false, "这台电视已经有别的设备管理应用，不能再开启")
                // 系统只回了一句「不能设置」，没说原因：多数是电视厂商把这个功能锁掉了（比如创维酷开系统）
                o.contains("Can't set package", true) || o.contains("Cannot set", true) -> Step("高级管理模式", false,
                    "这台电视的系统不允许开启（厂商限制）。如果电视登录了厂商账号，可以退出账号再试一次；还是不行就不用管它——" +
                        "默认桌面、无障碍守护、定时答题都不受影响，应用升级会改用调试服务安装")
                else -> Step("高级管理模式", false, o.take(200))
            }
        }
    } catch (e: Throwable) {
        Step("连接电视的调试服务", false, friendly(e))
    }

    /**
     * 通过调试服务安装应用（升级用）。有的电视（比如创维酷开）不让应用自己装应用，
     * 但网络调试打开时，可以像电脑上的 adb install 一样装，不弹系统的安装确认。
     * 电视管家自己要放在最后（装它的时候它会被重启）。
     */
    fun install(ctx: Context, apks: List<File>): Step = try {
        withAdb(ctx) { adb ->
            // 安装失败时 dadb 会抛出异常（带上系统给的原因）
            for (f in apks) adb.install(f, "-r")
            Step("安装更新", true)
        }
    } catch (e: Throwable) {
        Step("安装更新", false, friendly(e))
    }

    private fun friendly(e: Throwable): String {
        val m = (e.message ?: e.javaClass.simpleName)
        return when {
            "refused" in m.lowercase() || "connect" in m.lowercase() ->
                "连不上电视的调试服务：请确认「开发者选项 → 网络调试 / ADB 调试」已打开"
            "auth" in m.lowercase() || "timeout" in m.lowercase() || "timed out" in m.lowercase() ->
                "电视没有允许调试：再试一次，电视弹出「是否允许调试」时选「始终允许」"
            else -> m.take(160)
        }
    }
}

/** 「一键开启」的界面流程：检查网络调试 → 提示电视会弹窗 → 后台执行 → 显示结果 */
object OneClick {
    private const val ENABLE_HELP =
        "需要先打开电视的「网络调试」（只需一次）：\n\n" +
            "1. 电视「设置 → 关于」里，连续按「版本号」或「系统版本」7 次左右，打开开发者选项\n" +
            "2. 在「开发者选项」里打开「网络调试」或「ADB 调试」\n" +
            "3. 回到这里再点一次\n\n" +
            "各品牌的位置略有不同，找不到的话可以在「设备检测」里导出设备信息发给客服。"

    fun run(act: android.app.Activity, title: String, intro: String, work: (Context) -> List<LocalAdb.Step>, done: () -> Unit) {
        Thread {
            val ok = LocalAdb.reachable()
            act.runOnUiThread {
                if (act.isFinishing) return@runOnUiThread
                if (!ok) {
                    com.jianzhuomian.core.Ui.info(act, title, ENABLE_HELP); return@runOnUiThread
                }
                com.jianzhuomian.core.Ui.confirm(act, title,
                    intro + "\n\n接下来电视会弹出「是否允许调试」，请用遥控器选「始终允许」或「一律允许」。", "开始") {
                    android.widget.Toast.makeText(act, "正在设置，请在电视弹窗里选「允许」…", android.widget.Toast.LENGTH_LONG).show()
                    Thread {
                        val steps = work(act.applicationContext)
                        act.runOnUiThread {
                            if (act.isFinishing) return@runOnUiThread
                            val text = steps.joinToString("\n") { (if (it.ok) "✓ " else "✗ ") + it.name + (if (it.detail.isNotEmpty()) "：" + it.detail else "") }
                            com.jianzhuomian.core.Ui.info(act, if (steps.all { it.ok }) "设置完成" else "部分没有完成", text +
                                "\n\n设置好以后，可以回到开发者选项把「网络调试」关掉。")
                            done()
                        }
                    }.start()
                }
            }
        }.start()
    }
}
