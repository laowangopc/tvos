package com.jianzhuomian.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * 三个应用共享的"家庭数据"：家长密码、孩子/家长模式、孩子可用的应用、主题等。
 *
 * 每个应用在本地各存一份（SharedPreferences），任何一处修改都会通过 [FamilyProvider]
 * 推送给其它已安装的同签名应用；每个键带修改时间戳，合并时新的覆盖旧的。
 * 这样任何一个应用被卸载，其它应用照样能正常工作。
 */
object Family {
    const val PERM = "com.jianzhuomian.permission.FAMILY"
    private const val TAG = "Family"

    // ---- 键
    const val PIN = "pin"
    const val PARENT_UNTIL = "parent_until"
    const val PARENT_TIMEOUT = "parent_timeout"     // 分钟，0 = 不自动结束
    const val SCREEN_OFF_KID = "screen_off_kid"     // "1" 关屏后回到孩子模式
    const val KID_APPS = "kid_apps"                 // 孩子模式下可用的应用（\n 分隔）
    const val THEME = "theme"

    private const val FOREVER = Long.MAX_VALUE / 4

    private lateinit var sp: SharedPreferences
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<() -> Unit>()

    /** 应用可以注册额外的跨应用调用（比如答题应用提供 "quiz_status"） */
    val handlers = HashMap<String, (Bundle?) -> Bundle?>()

    @Synchronized
    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        app = ctx.applicationContext
        sp = app.getSharedPreferences("family", Context.MODE_PRIVATE)
        if (!sp.getBoolean("_pulled", false)) {
            // 第一次运行：从已安装的兄弟应用拉取数据（比如之前已设置好的家长密码）。
            // 必须在后台做：拉取会把另外两个应用冷启动，它们又会反过来拉一圈，
            // 放在界面线程里，装好后第一次打开桌面会黑屏卡好几秒
            Thread {
                pull()
                sp.edit().putBoolean("_pulled", true).apply()
            }.start()
        }
    }

    fun get(k: String): String? = sp.getString(k, null)

    /** init 之后才有；给不方便传 Context 的地方（比如主题）用 */
    internal fun appOrNull(): Context? = if (::app.isInitialized) app else null
    fun getLong(k: String, def: Long = 0L) = get(k)?.toLongOrNull() ?: def
    fun getInt(k: String, def: Int) = get(k)?.toIntOrNull() ?: def
    fun getBool(k: String, def: Boolean) = get(k)?.let { it == "1" } ?: def
    fun getSet(k: String): Set<String>? = get(k)?.split('\n')?.filter { it.isNotEmpty() }?.toSet()

    fun put(k: String, v: String) = putAll(mapOf(k to v))
    fun put(k: String, v: Boolean) = put(k, if (v) "1" else "0")
    fun put(k: String, v: Set<String>) = put(k, v.sorted().joinToString("\n"))

    fun putAll(values: Map<String, String>) {
        val t = System.currentTimeMillis()
        val b = Bundle()
        val e = sp.edit()
        for ((k, v) in values) {
            e.putString(k, v).putLong("$k@t", t)
            b.putString(k, v)
            b.putLong("$k@t", t)
        }
        e.apply()
        notifyChanged()
        Thread { push(b) }.start()
    }

    // ---- 常用封装

    val pin: String? get() = get(PIN)?.takeIf { it.length == 4 }

    fun isParentMode(now: Long = System.currentTimeMillis()) = getLong(PARENT_UNTIL) > now

    fun parentUntil() = getLong(PARENT_UNTIL)

    fun isParentForever() = parentUntil() >= FOREVER

    fun enterParentMode() {
        val m = getInt(PARENT_TIMEOUT, 30)
        put(PARENT_UNTIL, (if (m <= 0) FOREVER else System.currentTimeMillis() + m * 60_000L).toString())
    }

    fun enterKidMode() = put(PARENT_UNTIL, "0")

    /** 孩子模式下可用的应用；从没设置过时默认只有答题 */
    fun kidApps(): Set<String> = getSet(KID_APPS) ?: setOf(Peers.QUIZ)

    fun setKidApp(pkg: String, allowed: Boolean) {
        val s = kidApps().toMutableSet()
        if (allowed) s += pkg else s -= pkg
        put(KID_APPS, s)
    }

    // ---- 监听（本进程内）

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }
    private fun notifyChanged() = main.post { listeners.toList().forEach { it() } }

    // ---- 同步

    fun dump(): Bundle {
        val b = Bundle()
        for ((k, v) in sp.all) {
            if (k.startsWith("_") || k.endsWith("@t")) continue
            b.putString(k, v as? String ?: continue)
            b.putLong("$k@t", sp.getLong("$k@t", 0L))
        }
        return b
    }

    /** 合并别的应用推送过来的数据：每个键只保留时间戳更新的那一份 */
    fun merge(b: Bundle) {
        var changed = false
        val e = sp.edit()
        for (k in b.keySet()) {
            if (k.endsWith("@t")) continue
            val t = b.getLong("$k@t", 0L)
            if (t > sp.getLong("$k@t", -1L)) {
                e.putString(k, b.getString(k)).putLong("$k@t", t)
                changed = true
            }
        }
        if (changed) {
            e.apply()
            notifyChanged()
        }
    }

    private fun uri(pkg: String) = Uri.parse("content://$pkg.family")

    private fun peersInstalled(): List<String> =
        Peers.ALL.filter { it != app.packageName && app.packageManager.resolveContentProvider("$it.family", 0) != null }

    private fun push(b: Bundle) {
        for (p in peersInstalled()) {
            try {
                app.contentResolver.call(uri(p), "merge", null, b)
            } catch (e: Exception) {
                Log.w(TAG, "推送到 $p 失败", e)
            }
        }
    }

    fun pull() {
        for (p in peersInstalled()) {
            try {
                app.contentResolver.call(uri(p), "dump", null, null)?.let { merge(it) }
            } catch (e: Exception) {
                Log.w(TAG, "从 $p 拉取失败", e)
            }
        }
    }

    /** 调用兄弟应用注册的方法，比如向答题应用查询当前是否需要答题 */
    fun call(pkg: String, method: String, extras: Bundle? = null): Bundle? = try {
        app.contentResolver.call(uri(pkg), method, null, extras)
    } catch (e: Exception) {
        null
    }

    private var screenReceiverRegistered = false

    /** 关屏后自动回到孩子模式（可在设置里关闭） */
    fun watchScreenOff(ctx: Context) {
        init(ctx)
        if (screenReceiverRegistered) return
        screenReceiverRegistered = true
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (getBool(SCREEN_OFF_KID, true) && isParentMode() && !isParentForever()) enterKidMode()
            }
        }, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }
}
