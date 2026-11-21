package com.jianzhuomian.manager

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import com.jianzhuomian.core.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 电视管家：管理电视上的所有应用（包括本套桌面和内置应用）。
 * - 卸载：普通模式会弹系统确认框；设备所有者模式下免确认
 * - 隐藏（仅设备所有者模式）：对系统预装应用也有效，可随时恢复
 * - 安装新应用：打开当贝市场等应用市场
 */
class ManagerActivity : TvActivity() {

    class Pkg(
        val pkg: String, val label: String, val icon: Drawable?, val system: Boolean,
        val launchable: Boolean, val version: String, val installedAt: Long, val hidden: Boolean,
    )

    companion object {
        /** 已知的应用市场（包名 → 名称）；另外也会按名称自动识别 */
        val MARKETS = listOf(
            "com.dangbeimarket" to "当贝市场",
            "com.shafa.market" to "沙发管家",
            "com.android.vending" to "Google Play",
        )
    }

    private lateinit var ui: SettingsList
    private var ready = false
    private var pkgs: List<Pkg> = emptyList()
    private val prefs by lazy { getSharedPreferences("manager", MODE_PRIVATE) }
    private var showAllSystem: Boolean
        get() = prefs.getBoolean("all_system", false)
        set(v) = prefs.edit().putBoolean("all_system", v).apply()
    private var showSystem: Boolean
        get() = prefs.getBoolean("show_system", false)
        set(v) = prefs.edit().putBoolean("show_system", v).apply()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = SettingsList(this, "电视管家", "管理电视上的所有应用\nOK 打开操作菜单", R.drawable.hero_manager) { build() }
        setContentView(ui.view)
        Pin.verify(this, onCancel = { finish() }) {
            Family.enterParentMode() // 家长在操作电视，期间不出题
            ready = true
            ui.render(null)
            if (!openMemberIfAsked(intent)) {
                pendingIntent = intent
                Pro.remindExpiring(this)
            } // 应用列表读好之后再处理（比如桌面长按「卸载」跳过来）
            reload(null)
        }
    }

    private val pkgReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            if (ready) reload()
        }
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(pkgReceiver, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        })
    }

    override fun onStop() {
        try {
            unregisterReceiver(pkgReceiver)
        } catch (_: Exception) {
        }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (ready && openMemberIfAsked(intent)) return
        if (ready && !loading && pkgs.isNotEmpty()) handleIntent(intent) else pendingIntent = intent
    }

    override fun onResume() {
        super.onResume()
        if (ready) reload()
    }

    /** 其他应用里点了会员功能，跳过来开通；设置向导点了「一键开启」，跳到设备检测并直接开始 */
    private fun openMemberIfAsked(i: Intent?): Boolean {
        if (i?.getBooleanExtra(Peers.EXTRA_ONECLICK, false) == true) {
            i.removeExtra(Peers.EXTRA_ONECLICK)
            startActivity(Intent(this, DeviceActivity::class.java).putExtra(DeviceActivity.EXTRA_AUTO_ONECLICK, true))
            return true
        }
        if (i?.getBooleanExtra(Peers.EXTRA_MEMBER, false) != true) return false
        i.removeExtra(Peers.EXTRA_MEMBER)
        Legal.ensure(this) { startActivity(Intent(this, MemberActivity::class.java)) }
        return true
    }

    /** 桌面长按"卸载"时会带着包名跳过来 */
    private fun handleIntent(i: Intent?) {
        val pkg = i?.getStringExtra(Peers.EXTRA_UNINSTALL) ?: return
        i.removeExtra(Peers.EXTRA_UNINSTALL)
        pkgs.firstOrNull { it.pkg == pkg }?.let { uninstall(it) }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    // ------------------------------------------------------------ 数据

    private var loading = false
    private var pendingIntent: Intent? = null
    private var reloadAgain = false

    /** 在后台读应用列表（应用多的电视上要好几百毫秒），读完再刷新界面 */
    private fun reload(focus: String? = currentFocus?.tag as? String) {
        if (loading) { reloadAgain = true; return }
        loading = true
        Thread {
            val list = try { readPackages() } catch (e: Exception) { null }
            runOnUiThread {
                loading = false
                if (isFinishing) return@runOnUiThread
                if (list != null) pkgs = list
                ui.render(focus)
                pendingIntent?.let { pendingIntent = null; handleIntent(it) }
                if (reloadAgain) { reloadAgain = false; reload() }
            }
        }.start()
    }

    private fun readPackages(): List<Pkg> {
        val pm = packageManager
        val launch = Apps.launchable(this).associateBy { it.pkg }
        val hiddenSet = if (Owner.isOwner(this)) Owner.hiddenApps(this) else emptySet()
        val out = ArrayList<Pkg>()
        for (pi in pm.getInstalledPackages(0)) {
            val ai = pi.applicationInfo ?: continue
            val sys = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0
            val l = launch[pi.packageName]
            if (sys && l == null && !showAllSystem) continue
            out += Pkg(
                pi.packageName,
                l?.label ?: ai.loadLabel(pm).toString(),
                l?.icon ?: safeIcon(ai),
                sys, l != null || pi.packageName == packageName,
                pi.versionName ?: "", pi.firstInstallTime, false
            )
        }
        // 被隐藏的应用不会出现在普通列表里，单独补上
        @Suppress("DEPRECATION")
        val flag = if (Build.VERSION.SDK_INT >= 24) PackageManager.MATCH_UNINSTALLED_PACKAGES else PackageManager.GET_UNINSTALLED_PACKAGES
        for (h in hiddenSet) {
            if (out.any { it.pkg == h }) continue
            try {
                val ai = pm.getApplicationInfo(h, flag)
                out += Pkg(h, ai.loadLabel(pm).toString(), safeIcon(ai), ai.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    false, "", 0L, true)
            } catch (_: Exception) {
            }
        }
        return out.sortedBy { it.label }
    }

    private fun safeIcon(ai: ApplicationInfo): Drawable? = try {
        ai.loadIcon(packageManager)
    } catch (_: Exception) {
        null
    }

    private fun markets(): List<Pair<String, String>> {
        val found = LinkedHashMap<String, String>()
        for ((p, n) in MARKETS) if (Peers.installed(this, p)) found[p] = n
        for ((pkg, label) in Apps.labels(this)) {
            val l = label.lowercase()
            if (listOf("市场", "商店", "store", "market").any { it in l }) found.putIfAbsent(pkg, label)
        }
        return found.toList()
    }

    // ------------------------------------------------------------ 界面

    private fun SettingsList.build() {
        val act = this@ManagerActivity
        val owner = Owner.isOwner(act)

        if (License.enabled || Remote.configured) {
            header("家长服务")
            if (Remote.configured) action("remote", "手机远程管理", "▶", sub = "用手机给孩子加时、暂停答题、查看今日答题") {
                Legal.ensure(act) { startActivity(Intent(act, RemoteActivity::class.java)) }
            }
            if (License.enabled) {
                val state = when (val c = License.check(act)) {
                    is License.Check.Valid -> if (c.info.revoked) "已撤销 ▶" else "已开通 ▶"
                    is License.Check.Expired -> "已过期 ▶"
                    else -> "未开通 ▶"
                }
                action("member", "家长会员", state, sub = "错题本、学习报告、手机远程管理") {
                    Legal.ensure(act) { startActivity(Intent(act, MemberActivity::class.java)) }
                }
            }
        }

        header("关于")
        if (Update.configured) action("update", "应用更新", if (Update.available()) "有新版本 ${Update.latestName()} ▶" else "▶") {
            Legal.ensure(act) { startActivity(Intent(act, UpdateActivity::class.java)) }
        }
        action("about", "关于与帮助", "▶", sub = "联系客服、隐私政策、用户协议") { startActivity(Intent(act, AboutActivity::class.java)) }

        header("适配")
        val prof = DeviceProfile.match(act, Device.info(act))
        action("device", "设备检测与适配指引", (prof?.name ?: "未收录") + " ▶",
            sub = "查看这台电视的适配情况和分步指引") { startActivity(Intent(act, DeviceActivity::class.java)) }

        header("安装新应用")
        val ms = markets()
        action("market", "打开应用市场", if (ms.isEmpty()) "未安装 ▶" else ms.joinToString("、") { it.second } + " ▶",
            sub = "通过当贝市场等应用市场下载安装新应用") { openMarket(ms) }

        header("高级管理模式")
        if (owner) {
            info("已开启：卸载应用免确认，可以隐藏系统预装应用，可以锁定默认桌面。")
            val home = Owner.lockedHome(act)
            val pro = Pro.on(act)
            // 会员功能：开启要会员；已经开着的随时可以关
            action("lock_home", "锁定默认桌面", if (home != null) labelOf(home) else if (pro) "未锁定 ▶" else "${Pro.BADGE} ▶",
                sub = "防止被改回电视原来的桌面") {
                if (home == null && !pro) Pro.ask(act, "锁定默认桌面", "锁定后，电视的系统更新或其他应用都改不掉默认桌面，孩子也切不回原来的桌面。")
                else chooseLockHome()
            }
            toggle("protect", "防止在系统设置里卸载本套应用", { Owner.protectOn(act) },
                sub = if (pro || Owner.protectOn(act)) "桌面、每日一练、电视管家；在管家里卸载不受影响" else "会员功能") {
                if (it && !pro) {
                    Pro.ask(act, "防卸载", "开启后，孩子在系统设置里卸载不了桌面、每日一练和电视管家。")
                    render("protect")
                } else Owner.setProtect(act, it)
            }
            action("release", "解除高级管理模式", "▶", sub = "会先恢复所有隐藏的应用和桌面锁定") {
                Ui.confirm(act, "解除高级管理模式？", "隐藏的应用会全部恢复，默认桌面锁定和防卸载保护也会取消。") {
                    Owner.release(act); reload(); render()
                }
            }
        } else {
            action("owner_help", "未开启", "一键开启 ▶",
                sub = "开启后可免确认卸载、隐藏原厂桌面和广告等预装应用、锁定默认桌面") { ownerHelp() }
        }

        val user = pkgs.filter { !it.system && !it.hidden }
        if (pkgs.isEmpty() && loading) {
            header("我安装的应用")
            info("正在读取应用列表…")
            return
        }
        header("我安装的应用（${user.size}）")
        for (p in user) appRow(p)

        val hidden = pkgs.filter { it.hidden }
        if (hidden.isNotEmpty()) {
            header("已隐藏的应用（${hidden.size}）")
            for (p in hidden) appRow(p)
        }

        header("系统预装应用")
        toggle("show_system", "显示系统预装应用", { showSystem }) { showSystem = it; render("show_system") }
        if (showSystem) {
            toggle("all_system", "包括没有图标的系统组件", { showAllSystem },
                sub = "厂商的广告、推送服务通常在这里（谨慎操作）") { showAllSystem = it; reload("all_system") }
            for (p in pkgs.filter { it.system && !it.hidden }) appRow(p)
        }
    }

    private fun SettingsList.appRow(p: Pkg) {
        val tags = mutableListOf<String>()
        // 不显示版本号、安装日期：对家长没有用
        if (p.pkg in Peers.ALL) tags += "本套应用"
        if (p.launchable) tags += if (p.pkg in Family.kidApps()) "孩子可用" else "仅家长"
        action("pkg:${p.pkg}", p.label, if (p.hidden) "已隐藏" else "▶", p.icon, tags.joinToString(" · ")) { appMenu(p) }
    }

    private fun labelOf(pkg: String) = try {
        packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString()
    } catch (_: Exception) {
        pkg
    }

    // ------------------------------------------------------------ 操作

    private fun appMenu(p: Pkg) {
        val owner = Owner.isOwner(this)
        val acts = mutableListOf<Pair<String, () -> Unit>>()
        if (p.launchable && !p.hidden && p.pkg != packageName) acts += "打开" to { Apps.launch(this, p.pkg) }
        if (p.launchable && !p.hidden) {
            val ok = p.pkg in Family.kidApps()
            acts += (if (ok) "不让孩子使用" else "允许孩子使用") to { Family.setKidApp(p.pkg, !ok); ui.render() }
        }
        if (!p.system && !p.hidden) acts += "卸载" to { uninstall(p) }
        if (owner) {
            if (p.hidden) acts += "取消隐藏" to { setHidden(p, false) }
            else if (p.pkg != packageName) acts += "隐藏（可恢复）" to { setHidden(p, true) }
        }
        if (p.system && !owner) acts += "如何移除这个预装应用" to { systemHelp(p) }
        if (!p.hidden) acts += "应用信息（停用、清除数据）" to { Apps.openDetails(this, p.pkg) }
        Ui.choose(this, p.label, acts.map { it.first }) { acts[it].second() }
    }

    /** 防止把电视上唯一的桌面删掉，导致开机后没有桌面可用 */
    private fun homeSafe(pkg: String, verb: String): Boolean {
        val homes = Apps.homeApps(this).filter { !it.className.contains("FallbackHome") }
        if (homes.none { it.packageName == pkg }) return true
        if (homes.any { it.packageName != pkg }) return true
        Ui.info(this, "不能$verb", "「${labelOf(pkg)}」是电视上唯一的桌面，${verb}后开机将没有桌面可用。\n请先安装其他桌面应用。")
        return false
    }

    private fun uninstall(p: Pkg) {
        if (!homeSafe(p.pkg, "卸载")) return
        val owner = Owner.isOwner(this)
        if (p.pkg == packageName && owner) {
            Ui.info(this, "需要先解除", "电视管家开启了高级管理模式，系统不允许直接卸载。请先在本页「解除高级管理模式」。")
            return
        }
        val extra = when (p.pkg) {
            Peers.LAUNCHER -> "\n\n卸载后会回到电视原来的桌面（或其他桌面）。"
            Peers.QUIZ -> "\n\n卸载后不会再定时出题。"
            packageName -> "\n\n卸载后将无法在这里管理应用。"
            else -> ""
        }
        Ui.confirm(this, "卸载「${p.label}」？", (if (owner) "将直接卸载，不再弹出系统确认。" else "接下来电视会弹出系统确认框。") + extra, "卸载") {
            if (owner) {
                Owner.setUninstallBlocked(this, p.pkg, false)
                if (Owner.lockedHome(this) == p.pkg) Owner.unlockHome(this)
            }
            val pi = PendingIntent.getBroadcast(
                this, p.pkg.hashCode(),
                Intent(this, UninstallReceiver::class.java).putExtra("label", p.label),
                PendingIntent.FLAG_UPDATE_CURRENT
            )
            try {
                packageManager.packageInstaller.uninstall(p.pkg, pi.intentSender)
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${p.pkg}")))
                } catch (_: Exception) {
                    Apps.openDetails(this, p.pkg)
                }
            }
        }
    }

    private fun setHidden(p: Pkg, hide: Boolean) {
        if (hide && !homeSafe(p.pkg, "隐藏")) return
        val go = {
            if (hide && Owner.lockedHome(this) == p.pkg) Owner.unlockHome(this)
            if (Owner.setHidden(this, p.pkg, hide)) toast(if (hide) "已隐藏「${p.label}」" else "已恢复「${p.label}」")
            else toast("系统不允许操作这个应用")
            reload(); ui.render()
        }
        if (hide) Ui.confirm(this, "隐藏「${p.label}」？", "隐藏后它不会再运行、也不会出现在任何地方，可以随时在这里恢复。", "隐藏") { go() }
        else go()
    }

    private fun chooseLockHome() {
        val homes = Apps.homeApps(this).filter { !it.className.contains("FallbackHome") }
        val items = homes.map { labelOf(it.packageName) } + "取消锁定"
        Ui.choose(this, "锁定默认桌面", items) { w ->
            if (w < homes.size) {
                val c: ComponentName = homes[w]
                if (Owner.lockHome(this, c)) toast("已锁定为「${labelOf(c.packageName)}」") else toast("锁定失败")
            } else Owner.unlockHome(this)
            ui.render("lock_home")
        }
    }

    private fun openMarket(ms: List<Pair<String, String>>) {
        when (ms.size) {
            0 -> Ui.info(
                this, "还没有应用市场",
                "推荐安装「当贝市场」：在当贝官网（dangbei.com）下载安装包，用 U 盘拷到电视上安装。\n\n" +
                    "装好后回到这里，就可以一键打开应用市场。新装的应用默认「仅家长」可用。"
            )
            1 -> Apps.launch(this, ms[0].first)
            else -> Ui.choose(this, "选择应用市场", ms.map { it.second }) { Apps.launch(this, ms[it].first) }
        }
    }

    private fun ownerHelp() {
        // 不需要电脑：电视管家连接电视自己的调试服务来开启
        OneClick.run(this, "开启高级管理模式",
            "开启后：卸载应用免确认、可以隐藏原厂桌面和广告等预装应用、可以锁定默认桌面、可以防止孩子在系统设置里卸载本套应用。" +
                "随时可以在这里解除，解除时会自动恢复所有改动。\n\n" +
                "注意：系统要求电视上没有登录任何账号，否则会失败（会提示你先退出账号）。",
            { listOf(LocalAdb.setDeviceOwner(it)) }) { reload() }
    }

    private fun systemHelp(p: Pkg) {
        Ui.info(
            this, "移除预装应用「${p.label}」",
            "预装应用不能直接卸载，有两种办法：\n\n" +
                "1. 「应用信息」里如果有「停用」按钮，可以直接停用\n" +
                "2. 开启「高级管理模式」后，在这里「隐藏」（可随时恢复）\n\n" +
                "请不要移除系统设置、输入法、电视信号源等核心组件。"
        )
    }
}
