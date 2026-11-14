package com.jianzhuomian.manager

import android.os.Bundle
import android.widget.Toast
import com.jianzhuomian.core.*

/** 关于与帮助：版本、客服联系方式、隐私政策、用户协议、撤回同意 */
class AboutActivity : TvActivity() {

    private lateinit var ui: SettingsList

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = SettingsList(this, "关于与帮助", "简桌面 ${BuildConfig.VERSION_NAME}\n\n返回键退出") { build() }
        setContentView(ui.view)
        ui.render()
    }

    private fun SettingsList.build() {
        val act = this@AboutActivity

        header("联系我们")
        action("contact", "客服", Legal.contact, sub = "付了款没开通、换了电视、功能用不了，都可以找我们") {}
        action("code", "本机编号", License.pretty(License.deviceCode(act)), sub = "联系客服时请提供这个编号") {}

        header("协议")
        action("privacy", "隐私政策", "查看 ▶") { TvDialog.longText(act, "隐私政策", Legal.text(act, "privacy")) }
        action("terms", "用户协议", "查看 ▶") { TvDialog.longText(act, "用户协议", Legal.text(act, "terms")) }
        if (Legal.accepted() && !Legal.upToDate()) {
            action("agree", "隐私政策已更新", "查看并同意 ▶", sub = "新增学习报告的说明；同意后家长手机上才能看到学习报告和错题") {
                Legal.ensure(act) { render("privacy") }
            }
        }
        if (Legal.accepted()) {
            action("withdraw", "撤回同意", "▶", sub = "撤回后，会员、手机远程管理、自动升级等联网功能停止工作") {
                Ui.confirm(act, "撤回同意？", "本机的桌面、答题、应用管理照常可用。\n需要联网的功能会停止，直到你再次同意。", "撤回") {
                    Legal.withdraw()
                    Toast.makeText(act, "已撤回", Toast.LENGTH_SHORT).show()
                    render("privacy")
                }
            }
        } else {
            action("agree", "同意隐私政策和用户协议", "▶", sub = "同意后才能使用会员、手机远程管理、自动升级") {
                Legal.ensure(act) { render("privacy") }
            }
        }

        header("关于")
        info("简桌面 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）\n运营者：${Legal.operator}")
    }
}
