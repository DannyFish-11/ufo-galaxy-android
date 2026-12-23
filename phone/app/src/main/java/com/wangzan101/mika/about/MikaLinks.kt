package com.wangzan101.mika.about

import java.net.URLEncoder

/**
 * 对外的地址都在这里。更新、反馈都走我们自己的仓库:原版 Mika 的安装包签名和内容都不是这一个,不能当更新装上来。
 * [UPSTREAM] 是这个 App 所基于的原项目:使用说明和离线语音包(它的发布附件)仍在那边。
 */
object MikaLinks {
    const val UPSTREAM = "https://github.com/wangzan101/Mika"
    const val UPSTREAM_RELEASES = "$UPSTREAM/releases"
    const val REPO = "https://github.com/DannyFish-11/ufo-galaxy-android"
    const val REPO_LABEL = "github.com/DannyFish-11/ufo-galaxy-android"
    const val README = "$UPSTREAM#readme"
    const val RELEASES = "$REPO/releases"
    const val NEW_ISSUE = "$REPO/issues/new"
    const val X = "https://x.com/wangzan101"
    const val X_HANDLE = "@wangzan101"
    /** 检查更新只问 GitHub 发布页(不登录,每小时有次数限制)。 */
    const val LATEST_RELEASE_API = "https://api.github.com/repos/DannyFish-11/ufo-galaxy-android/releases/latest"

    /** 反馈时预先填进问题模板的设备与版本信息。 */
    data class Device(
        val manufacturer: String,
        val model: String,
        val androidRelease: String,
        val sdk: Int,
        val versionName: String,
        val build: String,
    )

    /** 问题模板 .github/ISSUE_TEMPLATE/bug_report.yml;仓库关了空白问题,反馈必须指向模板。 */
    const val BUG_TEMPLATE = "bug_report.yml"

    /** 预先填进问题模板的字段(键是模板里的字段 id):Mika 版本、机型、安卓版本。 */
    fun issueFields(d: Device): Map<String, String> {
        return linkedMapOf(
            "mika-version" to "${d.versionName} (${d.build})",
            "model" to com.wangzan101.mika.core.device.DeviceIdentity.modelName(d.manufacturer, d.model),
            "system" to "${d.androidRelease} (SDK ${d.sdk})",
        )
    }

    /** 新建问题的地址:打开问题模板并预填字段;参数按 URL 编码(空格写成 %20)。 */
    fun issueUrl(d: Device): String =
        "$NEW_ISSUE?template=$BUG_TEMPLATE&" + issueFields(d).entries.joinToString("&") { (k, v) -> "$k=${encode(v)}" }

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
