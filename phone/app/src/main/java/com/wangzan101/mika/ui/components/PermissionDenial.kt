package com.wangzan101.mika.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.app.ActivityCompat
import com.wangzan101.mika.browser.ui.findActivity

/**
 * 运行时权限被拒过的记号，和「系统不再弹框、只能去 App 信息页打开」的判定，各入口通用（麦克风、相机、照片……）。
 *
 * 用法：权限请求的回调里只 [record]，别当场判断——首次弹框被按返回、点外面取消时 rationale 也是 false，
 * 有的系统 rationale 一直是 false，当场判断会把用户直接甩进设置页。下次用户再点时问 [blocked]：
 * 拒过、而且 [permissions] 没有一个还要「解释后再问」，才说明系统不会再弹框，这时才去 App 信息页（[appDetailsIntent]）。
 *
 * 记号存在 [prefs] 文件的 [key] 下；已经上线的入口的文件名和键存在用户手机上，不能改。
 */
internal class PermissionDenial(
    private val prefs: String,
    private val key: String,
    private vararg val permissions: String,
) {
    fun denied(context: Context): Boolean =
        context.getSharedPreferences(prefs, Context.MODE_PRIVATE).getBoolean(key, false)

    fun record(context: Context, denied: Boolean) =
        context.getSharedPreferences(prefs, Context.MODE_PRIVATE).edit().putBoolean(key, denied).apply()

    /** 拒过、而且系统不再弹框也不该再解释：只能去 App 的权限页打开。 */
    fun blocked(context: Context): Boolean {
        val activity = context.findActivity() ?: return false
        return isBlocked(denied(context)) { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
    }

    /** 判定本身：拒过，而且每一项权限系统都不要求「解释后再问」。 */
    internal fun isBlocked(denied: Boolean, showRationale: (String) -> Boolean): Boolean =
        denied && permissions.none(showRationale)
}

/** 本 App 的系统「App 信息」页，用户在那里打开被拒的权限。 */
internal fun appDetailsIntent(context: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
