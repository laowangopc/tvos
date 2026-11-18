package com.jianzhuomian.core

import android.app.Activity
import android.content.Context
import android.os.SystemClock

/**
 * 会员功能的统一开关。
 *
 * 免费版保留「管得住」：定时答题、孩子模式、家长密码、开机先答题等，永久免费。
 * 会员卖「管得更细、学得更好、更省心」：出题占比、自动读题、拼音专项、在线题库、全部主题、
 * 自定义壁纸、小组件、应用分组、锁定桌面和防卸载、手机远程、学习报告、错题复习。
 *
 * 只看「是不是有效会员」，不看证书里写了哪几项：老证书（比如永久会员）签发时还没有这些新功能，
 * 按单项判断会让老会员用不了。
 */
object Pro {
    /** 免费版可用的主题 */
    val FREE_THEMES = setOf("midnight", "graphite")

    private var at = 0L
    private var token: String? = null
    private var value = false

    /** 现在能不能用会员功能。验证证书要算签名，结果缓存 1 分钟（证书变了马上重算） */
    /** 仅供测试：强制会员 / 非会员 */
    var override: Boolean? = null

    fun on(ctx: Context): Boolean {
        override?.let { return it }
        if (!License.enabled) return true // 开发版没有配置公钥：一律可用
        Family.init(ctx)
        val t = Family.get(License.KEY_TOKEN)
        val now = SystemClock.elapsedRealtime()
        synchronized(this) {
            if (t == token && at != 0L && now - at < 60_000L) return value
        }
        val v = License.isMember(ctx)
        synchronized(this) { token = t; at = now; value = v }
        return v
    }

    /** 没有 Context 时用（主题）：Family 没初始化就按会员算，不影响界面 */
    fun onOrTrue(): Boolean = override ?: Family.appOrNull()?.let { on(it) } ?: true

    /** 会员功能入口：是会员就执行，否则弹出说明和「免费试用 / 开通」 */
    fun gate(act: Activity, name: String, what: String, ok: () -> Unit) {
        if (on(act)) ok() else ask(act, name, what)
    }

    fun ask(act: Activity, name: String, what: String) {
        TvDialog.confirm(act, "「$name」是会员功能", what +
            "\n\n每台电视可以免费试用一次，到期不会自动扣费。", "试用或开通") {
            if (!Peers.openMember(act)) Ui.info(act, "打不开电视管家", "请先安装「电视管家」，在里面开通会员。")
        }
    }

    /**
     * 到期提醒：会员（含试用）剩 3 天以内，或者到期 7 天以内，家长进入家长模式时提醒一次。
     * 一天最多一次，三个应用共用（记在 Family 里）。
     */
    fun remindExpiring(act: Activity) {
        if (!License.enabled || override != null) return
        val now = System.currentTimeMillis()
        val day = now / 86400_000L
        if (Family.getLong(KEY_REMINDED) == day) return
        val msg = expiryMessage(License.check(act), now) ?: return
        Family.put(KEY_REMINDED, day.toString())
        TvDialog.confirm(act, msg.first, msg.second, "去续费") {
            if (!Peers.openMember(act)) Ui.info(act, "打不开电视管家", "请先安装「电视管家」，在里面续费。")
        }
    }

    private const val KEY_REMINDED = "expiry_reminded_day"

    /** 纯函数，便于测试：要不要提醒、提醒什么。返回 (标题, 内容) */
    fun expiryMessage(c: License.Check, now: Long): Pair<String, String>? {
        val day = 86400_000L
        return when (c) {
            is License.Check.Valid -> {
                if (c.info.revoked) return null
                val left = c.info.expiresAt - now
                if (left > 3 * day) return null
                val d = ((left + day - 1) / day).coerceAtLeast(1)
                (if (d <= 1) "会员明天到期" else "会员还剩 $d 天") to
                    "到期后，出题占比、拼音专项、自动读题、手机远程管理、学习报告等会员功能会停止，已有的设置会保留，续费后自动恢复。\n\n现在续费，时间会接着累加。"
            }
            is License.Check.Expired -> {
                if (c.info.revoked || now - c.info.expiresAt > 7 * day) return null
                "会员已到期" to "出题占比、拼音专项、自动读题、手机远程管理、学习报告等会员功能已经停止。之前的设置都还在，续费后马上恢复。"
            }
            else -> null
        }
    }

    /** 设置列表里会员功能的标记 */
    const val BADGE = "会员"
}
