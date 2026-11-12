package com.jianzhuomian.manager

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.jianzhuomian.core.Peers

/**
 * 设备所有者（Device Owner）模式的能力封装。
 * 激活方式（只需一次，电视上不能登录任何账号）：
 *   adb shell dpm set-device-owner com.jianzhuomian.manager/.AdminReceiver
 */
object Owner {
    const val ACTIVATE_CMD = "adb shell dpm set-device-owner com.jianzhuomian.manager/.AdminReceiver"

    private fun dpm(ctx: Context) = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private fun admin(ctx: Context) = ComponentName(ctx, AdminReceiver::class.java)
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("owner", Context.MODE_PRIVATE)

    fun isOwner(ctx: Context) = try {
        dpm(ctx).isDeviceOwnerApp(ctx.packageName)
    } catch (_: Exception) {
        false
    }

    // ---- 隐藏应用（对系统预装应用也有效，可随时恢复）

    fun hiddenApps(ctx: Context): Set<String> = prefs(ctx).getStringSet("hidden", emptySet())!!.toSet()

    fun setHidden(ctx: Context, pkg: String, hidden: Boolean): Boolean {
        val ok = try {
            dpm(ctx).setApplicationHidden(admin(ctx), pkg, hidden)
        } catch (_: Exception) {
            false
        }
        if (ok || !hidden) {
            val s = hiddenApps(ctx).toMutableSet()
            if (hidden) s += pkg else s -= pkg
            prefs(ctx).edit().putStringSet("hidden", s).apply()
        }
        return ok
    }

    // ---- 锁定默认桌面

    fun lockedHome(ctx: Context): String? = prefs(ctx).getString("locked_home", null)

    fun lockHome(ctx: Context, home: ComponentName): Boolean = try {
        unlockHome(ctx)
        dpm(ctx).addPersistentPreferredActivity(
            admin(ctx),
            IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addCategory(Intent.CATEGORY_DEFAULT)
            },
            home
        )
        prefs(ctx).edit().putString("locked_home", home.packageName).apply()
        true
    } catch (_: Exception) {
        false
    }

    fun unlockHome(ctx: Context) {
        val p = lockedHome(ctx) ?: return
        try {
            dpm(ctx).clearPackagePersistentPreferredActivities(admin(ctx), p)
        } catch (_: Exception) {
        }
        prefs(ctx).edit().remove("locked_home").apply()
    }

    // ---- 防止在系统设置里卸载本套应用

    fun protectOn(ctx: Context) = prefs(ctx).getBoolean("protect", false)

    fun setProtect(ctx: Context, on: Boolean) {
        for (p in Peers.ALL) if (Peers.installed(ctx, p)) setUninstallBlocked(ctx, p, on)
        prefs(ctx).edit().putBoolean("protect", on).apply()
    }

    fun setUninstallBlocked(ctx: Context, pkg: String, blocked: Boolean) {
        try {
            dpm(ctx).setUninstallBlocked(admin(ctx), pkg, blocked)
        } catch (_: Exception) {
        }
    }

    /** 解除设备所有者：先恢复所有改动，再放弃权限 */
    @Suppress("DEPRECATION")
    fun release(ctx: Context) {
        for (p in hiddenApps(ctx)) setHidden(ctx, p, false)
        unlockHome(ctx)
        setProtect(ctx, false)
        try {
            dpm(ctx).clearDeviceOwnerApp(ctx.packageName)
        } catch (_: Exception) {
        }
    }
}
