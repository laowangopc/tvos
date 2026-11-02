package com.tvos.quizlauncher

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.widget.Toast

class AppEntry(val pkg: String, val label: String, val banner: Drawable?, val icon: Drawable?)

object AppList {
    /** 列出所有可启动的应用：电视应用（LEANBACK）优先，并使用它们的横幅图。 */
    fun query(ctx: Context): List<AppEntry> {
        val pm = ctx.packageManager
        val map = LinkedHashMap<String, AppEntry>()
        for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(cat)
            val list = try {
                pm.queryIntentActivities(intent, 0)
            } catch (_: Exception) {
                emptyList()
            }
            for (ri in list) {
                val ai = ri.activityInfo ?: continue
                val pkg = ai.packageName
                if (pkg == ctx.packageName || map.containsKey(pkg)) continue
                val banner = if (cat == Intent.CATEGORY_LEANBACK_LAUNCHER) {
                    try {
                        ai.loadBanner(pm) ?: ai.applicationInfo.loadBanner(pm)
                    } catch (_: Exception) {
                        null
                    }
                } else null
                val icon = try {
                    ri.loadIcon(pm)
                } catch (_: Exception) {
                    null
                }
                map[pkg] = AppEntry(pkg, ri.loadLabel(pm)?.toString() ?: pkg, banner, icon)
            }
        }
        return map.values.sortedBy { it.label }
    }

    fun launch(ctx: Context, pkg: String) {
        val pm = ctx.packageManager
        val i = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
        if (i == null) {
            Toast.makeText(ctx, "打不开这个应用", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            Toast.makeText(ctx, "打不开这个应用", Toast.LENGTH_SHORT).show()
        }
    }
}
