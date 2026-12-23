package com.wangzan101.mika.browser

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.wangzan101.mika.core.cap.web.ExternalLink
import com.wangzan101.mika.core.cap.web.WebUrlPolicy

/**
 * 用户浏览器里跳 App 的链接(intent:、weixin:// 这类自定义协议、tel:、mailto:、应用商店链接)怎么办,按安卓通用的 Intent 解析:
 * 有 App 接 → 问用户要不要打开;没有 → 网站给了备用网址就在这个标签里打开它;链接写明了包名 → 问要不要去应用商店;都没有 → 告诉用户打不开。
 * Agent 的标签不走这里(照旧不跳,告诉模型)。
 */
internal object AppLinks {
    /** 该做的事。 */
    sealed interface Plan {
        /** 问用户要不要交给 [appName](null = 不止一个 App 能接,由系统让用户选)打开;[store] 为去应用商店装。 */
        class Ask(val intent: Intent, val appName: String?, val store: Boolean) : Plan
        /** 在这个标签里打开网站给的备用网址。 */
        class Fallback(val url: String) : Plan
        /** 打不开。 */
        data object None : Plan
    }

    fun plan(context: Context, link: ExternalLink): Plan {
        intentOf(link)?.let { i -> handlers(context, i)?.let { return Plan.Ask(i, it.ifEmpty { null }, store = false) } }
        WebUrlPolicy.fallbackUrl(link)?.let { return Plan.Fallback(it) }
        link.packageName?.let { pkg ->
            val store = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).addCategory(Intent.CATEGORY_BROWSABLE)
            handlers(context, store)?.let { return Plan.Ask(store, it.ifEmpty { null }, store = true) }
        }
        return Plan.None
    }

    /**
     * 链接对应的系统 Intent。intent: 按系统规则解析,并照浏览器的通行做法去掉指定的组件和 selector(网页只能按链接的用意找 App);
     * 应用商店的网页地址换成 market://(否则会被浏览器自己接走);其余按 VIEW 打开。
     */
    private fun intentOf(link: ExternalLink): Intent? {
        val u = link.url.trim()
        val intent = when {
            u.startsWith("intent:", ignoreCase = true) -> runCatching { Intent.parseUri(u, Intent.URI_INTENT_SCHEME) }.getOrNull()
                ?.apply { component = null; selector = null }
            u.startsWith("http", ignoreCase = true) ->
                link.packageName?.let { Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$it")) }
            else -> Intent(Intent.ACTION_VIEW, Uri.parse(u))
        } ?: return null
        return intent.addCategory(Intent.CATEGORY_BROWSABLE)
    }

    /** 能接 [intent] 的 App(不算 Mika 自己):没有为 null;只有一个时是它的名字,不止一个时为空串。 */
    private fun handlers(context: Context, intent: Intent): String? {
        val pm = context.packageManager
        val apps = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .filter { it.activityInfo.packageName != context.packageName }
        if (apps.isEmpty()) return null
        return if (apps.distinctBy { it.activityInfo.packageName }.size == 1) apps.first().loadLabel(pm).toString() else ""
    }
}
