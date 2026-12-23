package com.wangzan101.mika.miniapp

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import com.wangzan101.mika.core.miniapp.UiProbe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.UUID

/**
 * 试跑新版界面（设计稿 §11.3 第 4 步）：主线程上建一个不加进窗口的 WebView（按 360×640 dp 排版），
 * 把这次的文件写进 `cacheDir/miniapp-probe/<随机>/`，用假的 `window.mika` 加载入口（不碰任何小应用的库），
 * 看 [WAIT_MS] 毫秒。收集：控制台的 ERROR（含未捕获的脚本错误、被 CSP 挡下的联网和 WebSocket）、小应用自己两个地址上 4xx/5xx 的请求、
 * 假桥记下的失败（调了清单里没有的动作），以及组件画出来的错误框（`.mk-error`：表、列不存在等）。
 * 结束后 destroy WebView、删临时目录。返回的每条是给模型看的英文原话，空列表即没问题。
 */
class WebUiProbe(context: Context) : UiProbe {
    private val app = context.applicationContext

    override suspend fun probe(manifest: MiniAppManifest, files: Map<String, ByteArray>): List<String> {
        val dir = File(app.cacheDir, "$PROBE_DIR/${UUID.randomUUID()}")
        try {
            withContext(Dispatchers.IO) {
                files.forEach { (path, bytes) -> dir.resolve(path).apply { parentFile?.mkdirs() }.writeBytes(bytes) }
            }
            return withContext(Dispatchers.Main) { run(manifest, dir) }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }
        }
    }

    private suspend fun run(manifest: MiniAppManifest, dir: File): List<String> {
        val errors = mutableListOf<String>()
        val web = WebView(app)
        try {
            val density = app.resources.displayMetrics.density
            val w = (WIDTH_DP * density).toInt()
            val h = (HEIGHT_DP * density).toInt()
            web.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            web.layout(0, 0, w, h)
            MiniAppWebSetup.install(web, PROBE_ID, dir, manifest, bridge = null, probeMode = true)
            // 包一层：拦截和跳转照 install 的规矩，另外记下自己地址上失败的请求
            val inner = web.webViewClient
            web.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    inner.shouldInterceptRequest(view, request)

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    inner.shouldOverrideUrlLoading(view, request)

                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) =
                    inner.onPageStarted(view, url, favicon)

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    val host = request.url.host
                    // WebView 自己会去取 /favicon.ico，页面没写它，不算页面的错
                    if (request.url.path == FAVICON) return
                    if (host == MiniAppWebSetup.APP_HOST || host == MiniAppWebSetup.LIB_HOST) {
                        errors += "HTTP ${response.statusCode} ${short(request.url.toString())}"
                    } else if (response.statusCode == 403 && "net" !in manifest.uses) {
                        errors += "blocked request to ${request.url}: the page cannot use the network unless the manifest declares uses: net"
                    }
                }
            }
            web.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        // 被 CSP 挡下的联网（含 WebSocket）也在这里报出来；没声明 net 时告诉模型为什么
                        val hint = if (CSP_MARK in m.message() && "net" !in manifest.uses) NET_HINT else ""
                        errors += "console error: ${m.message()} (${short(m.sourceId())}:${m.lineNumber()})$hint"
                    }
                    return true
                }
            }
            web.loadUrl(MiniAppWebSetup.entryUrl(manifest))
            delay(WAIT_MS)
            errors += collected(web) ?: listOf("the page did not respond within ${WAIT_MS / 1000} s (a script may be stuck in a loop)")
        } finally {
            web.stopLoading()
            web.destroy()
        }
        return errors.distinct()
    }

    /** 假桥记下的失败和组件里的错误框；页面不响应时为 null。 */
    private suspend fun collected(web: WebView): List<String>? {
        val reply = CompletableDeferred<String?>()
        web.evaluateJavascript(COLLECT) { reply.complete(it) }
        val raw = withTimeoutOrNull(COLLECT_WAIT_MS) { reply.await() } ?: return null
        return runCatching {
            // evaluateJavascript 回的是 JSON：JS 里 JSON.stringify 出的字符串再被编码成一个 JSON 字符串
            val inner = (Json.parseToJsonElement(raw) as JsonPrimitive).content
            (Json.parseToJsonElement(inner) as JsonArray).map { (it as JsonPrimitive).content }
        }.getOrElse {
            MikaLog.w(TAG, "probe result unreadable: $raw", it)
            emptyList()
        }
    }

    private fun short(url: String) = url.removePrefix("https://${MiniAppWebSetup.APP_HOST}/")

    private companion object {
        const val TAG = "MiniAppProbe"
        const val PROBE_ID = "probe"
        const val PROBE_DIR = "miniapp-probe"
        const val FAVICON = "/favicon.ico"
        const val CSP_MARK = "Content Security Policy"
        const val NET_HINT = " (the page cannot use the network unless the manifest declares uses: net)"
        const val WAIT_MS = 3_000L
        const val COLLECT_WAIT_MS = 1_000L
        const val WIDTH_DP = 360
        const val HEIGHT_DP = 640

        val COLLECT = """
            JSON.stringify((window.__mikaProbeErrors || []).map(function (e) { return 'bridge: ' + e; }).concat(
              Array.prototype.filter.call(document.querySelectorAll('.mk-error'), function (el) {
                return !el.hidden && el.textContent.trim();
              }).map(function (el) {
                var c = el.closest('mika-list,mika-form,mika-stat,mika-chart,mika-checklist,mika-calendar,mika-empty,mika-ask,mika-source-badge');
                return (c ? c.localName : 'component') + ': ' + el.textContent.trim();
              })))
        """.trimIndent()
    }
}
