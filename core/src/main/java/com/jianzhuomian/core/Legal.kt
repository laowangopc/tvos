package com.jianzhuomian.core

import android.content.Context

/**
 * 隐私政策和用户协议的同意状态。
 * 没同意之前，所有会上传信息的联网功能（会员、手机远程管理、自动升级检查）都不工作；本机功能照常可用。
 */
object Legal {
    /** 政策有重要变化时把这个数字加 1，会重新征求同意 */
    const val VERSION = 1
    private const val KEY = "legal_accepted"

    val operator: String get() = BuildConfig.OPERATOR_NAME.ifBlank { "（运营者信息待补充）" }
    val contact: String get() = BuildConfig.SUPPORT_CONTACT.ifBlank { "（客服联系方式待补充）" }

    fun accepted(): Boolean = Family.getLong(KEY).toInt() >= VERSION

    fun accept() = Family.put(KEY, VERSION.toString())

    fun withdraw() = Family.put(KEY, "0")

    /** 需要联网的功能入口用：已同意就直接继续，否则先征求同意 */
    fun ensure(act: android.app.Activity, onOk: () -> Unit) {
        Family.init(act)
        if (accepted()) return onOk()
        Ui.confirm(act, "隐私政策和用户协议", SUMMARY, "同意并继续") { accept(); onOk() }
    }

    fun text(ctx: Context, name: String): String = try {
        ctx.assets.open("legal/$name.txt").bufferedReader().use { it.readText() }
            .replace("{operator}", operator).replace("{contact}", contact)
    } catch (_: Exception) {
        ""
    }

    const val SUMMARY = "简桌面只收集让功能工作所必需的信息：\n\n" +
        "• 桌面、答题、家长密码等都只保存在电视本机\n" +
        "• 开通会员或手机远程管理时，会上传本机编号和答题状态（是否在答题、剩余时间、今日对错题数）\n" +
        "• 不收集孩子的姓名、照片、声音，不记录孩子看了什么\n\n" +
        "完整的《隐私政策》和《用户协议》可在「电视管家 → 关于与帮助」里查看。\n" +
        "不同意也可以使用，只是会员、手机远程管理、自动升级等联网功能不可用。"
}
