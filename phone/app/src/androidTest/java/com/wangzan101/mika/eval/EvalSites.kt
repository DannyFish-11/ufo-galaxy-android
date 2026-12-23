package com.wangzan101.mika.eval

import android.content.Context
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 评测用的模拟网站(测试包 assets 的 `eval-site/<站点>/`):每个站点一个 `<站点>.mika-eval.test` 域名,只由评测装进任务的浏览器
 * (`EvalHooks.webAssetLoaders`),不走网络。`.test` 是保留后缀,真实网络上不存在。
 * 站点里找不到的文件到 `eval-site/shared/` 找:各站共用的 `common.js`(把提交的内容记进本站的网页存储)和 `log.html`(列出记下的内容,
 * 给 web_has 核对)。题目的核对写 `https://<站点>.mika-eval.test/log.html`。
 */
object EvalSites {
    const val SUFFIX = ".mika-eval.test"
    val SITES = listOf("shop", "account", "health", "express", "office", "travel")

    val origins = SITES.map { "https://$it$SUFFIX" }

    fun loaders(context: Context): List<WebViewAssetLoader> = SITES.map { site ->
        WebViewAssetLoader.Builder().setDomain("$site$SUFFIX").addPathHandler("/", Files(context, site)).build()
    }

    /** 每题开跑前清掉模拟网站的网页存储:上一题、上一轮记下的提交和登录不留到这一题。 */
    suspend fun clearStorage() = withContext(Dispatchers.Main) {
        origins.forEach { WebStorage.getInstance().deleteOrigin(it) }
    }

    private class Files(private val context: Context, private val site: String) : WebViewAssetLoader.PathHandler {
        override fun handle(path: String): WebResourceResponse? {
            val name = path.substringBefore('?').ifEmpty { "index.html" }.let { if (it.endsWith("/")) it + "index.html" else it }
            if (".." in name) return null
            val stream = listOf("eval-site/$site/$name", "eval-site/shared/$name")
                .firstNotNullOfOrNull { runCatching { context.assets.open(it) }.getOrNull() } ?: return null
            return WebResourceResponse(mime(name), "utf-8", stream)
        }

        private fun mime(name: String) = when (name.substringAfterLast('.')) {
            "html" -> "text/html"
            "js" -> "text/javascript"
            "css" -> "text/css"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            else -> "application/octet-stream"
        }
    }
}
