package com.wangzan101.mika.cap.web

import android.content.Context
import android.webkit.WebView

/** 站点登记表和网页缓存;登记表是进程里那一份(App 给出,浏览器和标签池共用)。 */
object WebSites {
    fun registry(context: Context): SiteRegistry = WebOwner.of(context).webSites

    /**
     * 清掉 mika 网页配置的缓存。缓存是整个配置共用的,给一个视图就清掉全部:[open] 里有开着的就用它,
     * 没有时临时开一个同配置的看不见的标签来清,用完即关。主线程调用。
     */
    fun clearCache(context: Context, open: List<WebView> = emptyList()) {
        open.firstOrNull()?.let {
            runCatching { it.clearCache(true) }
            return
        }
        val tmp = WebTab(context.applicationContext, "clear", "settings")
        try {
            runCatching { tmp.view.clearCache(true) }
        } finally {
            tmp.destroy()
        }
    }
}
