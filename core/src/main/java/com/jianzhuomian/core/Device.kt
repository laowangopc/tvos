package com.jianzhuomian.core

import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager

/**
 * 设备识别与能力检测。全部只读系统信息、调系统接口，不涉及任何破解。
 *
 * - [info] 给出品牌、型号、系统、屏幕、内存等，用于匹配适配档案（见 [DeviceProfile]）。
 * - [capabilities] 逐项检测"这台电视上哪些能力可用"，家长据此知道还差哪一步。
 */
object Device {

    class Info(
        val brand: String,
        val manufacturer: String,
        val model: String,
        val product: String,
        val device: String,
        val androidRelease: String,
        val sdk: Int,
        val widthPx: Int,
        val heightPx: Int,
        val densityDpi: Int,
        val totalRamMb: Int,
        val abi: String,
        val isTv: Boolean,
    ) {
        /** 匹配档案时用的小写关键字串：品牌、厂商、型号、产品名拼在一起 */
        val matchKey = listOf(brand, manufacturer, model, product, device)
            .joinToString(" ").lowercase()

        /** 约定的设计尺寸是 960dp 宽；偏离越多，界面越可能需要特别适配 */
        val widthDp get() = if (densityDpi > 0) widthPx * 160 / densityDpi else 0

        val resolution get() = "${widthPx}×${heightPx}"

        /**
         * 低配：内存小于 2GB。
         * （不按 32 位 CPU 判断：国内很多电视芯片是 64 位，但为了省内存跑 32 位系统，按它判断会误伤。）
         */
        val lowEnd get() = totalRamMb in 1 until 2048
    }

    class Capabilities(
        val isDefaultHome: Boolean,
        val canOpenHomeSettings: Boolean,
        val hasOverlay: Boolean,
        val accessibilityOn: Boolean,
        val isDeviceOwner: Boolean,
        val hasAppMarket: Boolean,
        val launcherInstalled: Boolean,
        val quizInstalled: Boolean,
        val managerInstalled: Boolean,
        val otherHomes: Int,
    )

    @Volatile private var low: Boolean? = null

    /** 是否按低配设备运行（内存小，或适配档案标记了 low_end）：动效降帧、默认用静态壁纸。结果会缓存。 */
    fun isLowEnd(ctx: Context): Boolean = low ?: run {
        val i = info(ctx)
        (i.lowEnd || DeviceProfile.match(ctx, i)?.forceLowEnd == true).also { low = it }
    }

    fun info(ctx: Context): Info {
        val dm = Screen.system // 原始参数，不受界面缩放影响
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val isTv = ctx.packageManager.hasSystemFeature("android.software.leanback") ||
            ctx.packageManager.hasSystemFeature("android.hardware.type.television")
        return Info(
            brand = Build.BRAND ?: "",
            manufacturer = Build.MANUFACTURER ?: "",
            model = Build.MODEL ?: "",
            product = Build.PRODUCT ?: "",
            device = Build.DEVICE ?: "",
            androidRelease = Build.VERSION.RELEASE ?: "",
            sdk = Build.VERSION.SDK_INT,
            widthPx = maxOf(dm.widthPixels, dm.heightPixels),
            heightPx = minOf(dm.widthPixels, dm.heightPixels),
            densityDpi = dm.densityDpi,
            totalRamMb = (mem.totalMem / (1024 * 1024)).toInt(),
            abi = Build.SUPPORTED_ABIS?.firstOrNull() ?: "",
            isTv = isTv,
        )
    }

    /** 常见应用市场（和 ManagerActivity 保持一致） */
    private val MARKETS = listOf("com.dangbeimarket", "com.shafa.market", "com.android.vending")

    fun capabilities(ctx: Context): Capabilities {
        val pm = ctx.packageManager
        val homes = Apps.homeApps(ctx).filter { !it.className.contains("FallbackHome") }
        return Capabilities(
            isDefaultHome = Apps.defaultHome(ctx) == Peers.LAUNCHER,
            canOpenHomeSettings = Intent(Settings.ACTION_HOME_SETTINGS).resolveActivity(pm) != null,
            hasOverlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx),
            accessibilityOn = guardAccessibilityOn(ctx),
            isDeviceOwner = isDeviceOwner(ctx),
            hasAppMarket = MARKETS.any { Peers.installed(ctx, it) } ||
                Apps.labels(ctx).any { (_, label) -> listOf("市场", "商店", "store", "market").any { it in label.lowercase() } },
            launcherInstalled = Peers.installed(ctx, Peers.LAUNCHER),
            quizInstalled = Peers.installed(ctx, Peers.QUIZ),
            managerInstalled = Peers.installed(ctx, Peers.MANAGER),
            otherHomes = homes.count { it.packageName !in Peers.ALL },
        )
    }

    /** 守护用的无障碍服务（后续实现）；现在用名字约定来检测是否已开启 */
    const val GUARD_SERVICE = "${Peers.LAUNCHER}/.GuardAccessibilityService"

    fun guardAccessibilityOn(ctx: Context): Boolean = try {
        val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        am.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.id?.contains(Peers.LAUNCHER) == true }
    } catch (_: Exception) {
        false
    }

    fun isDeviceOwner(ctx: Context): Boolean = try {
        (ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager).isDeviceOwnerApp(ctx.packageName)
    } catch (_: Exception) {
        false
    }

    /** 导出为纯文本，便于家长截图或发给维护者排查 */
    fun report(ctx: Context): String {
        val i = info(ctx)
        val c = capabilities(ctx)
        fun yn(b: Boolean) = if (b) "是" else "否"
        return buildString {
            appendLine("# 简桌面 设备信息")
            appendLine("品牌/厂商：${i.brand} / ${i.manufacturer}")
            appendLine("型号：${i.model}  (product=${i.product}, device=${i.device})")
            appendLine("系统：Android ${i.androidRelease} (SDK ${i.sdk})")
            appendLine("屏幕：${i.resolution}  ${i.densityDpi}dpi  (${i.widthDp}dp 宽)")
            appendLine("内存：${i.totalRamMb} MB   CPU：${i.abi}")
            appendLine("电视模式(leanback)：${yn(i.isTv)}   低配：${yn(i.lowEnd)}")
            appendLine("matchKey：${i.matchKey}")
            appendLine("—— 能力 ——")
            appendLine("默认桌面：${yn(c.isDefaultHome)}   有桌面设置入口：${yn(c.canOpenHomeSettings)}")
            appendLine("悬浮窗：${yn(c.hasOverlay)}   无障碍守护：${yn(c.accessibilityOn)}")
            appendLine("设备所有者：${yn(c.isDeviceOwner)}   应用市场：${yn(c.hasAppMarket)}")
            appendLine("其它桌面数量：${c.otherHomes}")
            appendLine("适配档案：${DeviceProfile.match(ctx, i)?.name ?: "未收录（使用通用指引）"}")
        }
    }
}
