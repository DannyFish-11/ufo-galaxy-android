package com.wangzan101.mika.miniapp

import com.wangzan101.mika.diag.MikaLog
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.io.ByteArrayInputStream
import java.io.File

/**
 * 小应用页面的 WebView 设置（设计稿 §8.1、§8.3）：界面目录映射到 `https://app.mika.local/`，
 * 随 APK 带的组件库（assets `miniapp-lib/`）映射到 `https://lib.mika.local/`；别的地址只有清单声明了
 * `uses: net` 且是 https 才放行，否则回 403。拦截只看得到普通请求，WebSocket 看不到：小应用地址上回的每个文件都带
 * [contentSecurityPolicy]，没声明 net 时页面只能连自己和组件库。WebRTC 不归 CSP 管，也不是 net 该放开的东西：
 * 不论声明没声明 net，文档开始就拿掉它的构造器，页面自己加的 iframe 一插进文档也拿掉；同样不归 CSP 管的预连接
 * （`<link rel=preconnect|dns-prefetch>`）进文档之前去掉（[GUARD]）。
 * 不许文件地址、不开新窗口；离开 app.mika.local 的跳转拦下，真界面里交给系统浏览器（[handOffExternal]）。
 *
 * [install] 只设好 WebView，不加载；加载 [entryUrl]。试跑（`bridge == null`）时在页面脚本之前放一个假的 `window.mika`：
 * 查询给空表、写入回成功但不碰任何库、schema 是清单里的 tables 与 actions；页面调了清单里没有的动作记进
 * `window.__mikaProbeErrors`。真界面给 [Look]：页面脚本之前把主题变量放到 :root 上、放好 `window.mikaStrings`。
 */
object MiniAppWebSetup {
    const val APP_HOST = "app.mika.local"
    const val LIB_HOST = "lib.mika.local"

    /** 小应用界面入口的地址。 */
    fun entryUrl(manifest: MiniAppManifest): String = "https://$APP_HOST/" + manifest.ui.trimStart('/')

    /** 真界面给页面的外观与固定文字：[vars] 是 `--mika-*` 变量名到 CSS 值，[strings] 是组件库 FALLBACK 的那些键。 */
    data class Look(val vars: Map<String, String>, val strings: Map<String, String>)

    /** [appId] 只用来记日志：桥自己认小应用。[look] 只给真界面（试跑不放主题与文字）。 */
    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun install(
        web: WebView,
        appId: String,
        uiDir: File,
        manifest: MiniAppManifest,
        bridge: MiniAppBridge?,
        probeMode: Boolean,
        look: Look? = null,
        /** 页面的渲染进程没了（崩溃或被系统收回）：这个 WebView 不能再用，调用方拆掉换新的。 */
        onRenderGone: () -> Unit = {},
    ) {
        val context = web.context.applicationContext
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        val appLoader = WebViewAssetLoader.Builder().setDomain(APP_HOST)
            .addPathHandler("/", WebViewAssetLoader.InternalStoragePathHandler(context, uiDir))
            .build()
        val assets = WebViewAssetLoader.AssetsPathHandler(context)
        val libLoader = WebViewAssetLoader.Builder().setDomain(LIB_HOST)
            .addPathHandler("/", WebViewAssetLoader.PathHandler { path ->
                if (path.split('/').any { it == ".." }) null else assets.handle("$LIB_ASSETS/$path")
            })
            .build()
        val net = "net" in manifest.uses
        val csp = contentSecurityPolicy(net)
        val scripts = documentStartScripts(manifest, fakeBridge = bridge == null, look = look)
        if (bridge != null) web.addJavascriptInterface(bridge, BRIDGE_NAME)
        val documentStart = scripts.isNotEmpty() && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (documentStart) scripts.forEach { WebViewCompat.addDocumentStartJavaScript(web, it, setOf("https://$APP_HOST")) }

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                return when (url.host) {
                    // 自己的两个地址找不到文件时回 404，不让 WebView 真的去网上取
                    APP_HOST -> if (url.scheme == "https") withCsp(appLoader.shouldInterceptRequest(url) ?: notFound(), csp) else forbidden()
                    LIB_HOST -> if (url.scheme == "https") libLoader.shouldInterceptRequest(url) ?: notFound() else forbidden()
                    else -> if (net && url.scheme == "https") null else forbidden()
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (navigationAllowed(request.url)) return false
                // 试跑只拦不开；真界面里用户点了的外部链接交给系统浏览器。脚本自己跳（没有用户手势）不交：
                // 不然页面可以把数据编进地址、不经用户就开出浏览器去
                if (!probeMode && request.hasGesture()) handOffExternal(view, request.url)
                return true
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // 不处理的话整个 App 跟着退出
                MikaLog.w(TAG, "render process of $appId gone (crashed=${detail.didCrash()})")
                onRenderGone()
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                // 老 WebView 没有文档开始脚本：页面一开始就补上（可能晚于页面最前面的脚本）
                if (!documentStart && url != null && Uri.parse(url).host == APP_HOST) {
                    scripts.forEach { view.evaluateJavascript(it, null) }
                }
            }
        }
    }

    /** 只在小应用自己的地址里跳转。 */
    private fun navigationAllowed(url: Uri): Boolean = url.scheme == "https" && url.host == APP_HOST

    /**
     * 真界面（非试跑）里点了外部链接：只把 http、https 交给系统浏览器（用户自己看得到去哪），别的协议（intent:、
     * javascript:、自定义 scheme）一律只拦不开。试跑永远不会调到这里。
     */
    private fun handOffExternal(web: WebView, url: Uri) {
        if (url.scheme != "https" && url.scheme != "http") return
        val view = Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            web.context.startActivity(view)
        } catch (_: ActivityNotFoundException) {
            MikaLog.w(TAG, "no browser for an external link")
        }
    }

    /**
     * 小应用页面的 CSP。没声明 net：脚本、样式、图片、连接（含 WebSocket）都只能是自己和组件库；
     * 声明了 net：图片、媒体、字体、连接再放开 https（CSP3 里 https: 也放行 wss:，ws:、http: 仍然不行）。
     * 自己写成 `https://app.mika.local` 而不是 'self'：about:blank、srcdoc 的 iframe 的来源跟着父页面，写死不靠继承。
     * 框架只许 app.mika.local 自己的页面（那里文档开始脚本照样跑）。
     * 页面和组件都有内联脚本、样式，所以留 'unsafe-inline'；不许 eval、插件、Worker、表单提交。
     */
    internal fun contentSecurityPolicy(net: Boolean): String {
        val own = "https://$APP_HOST https://$LIB_HOST"
        val remote = if (net) " https:" else ""
        return listOf(
            "default-src $own",
            "script-src $own 'unsafe-inline'",
            "style-src $own 'unsafe-inline'",
            "img-src $own data: blob:$remote",
            "media-src $own data: blob:$remote",
            "font-src $own data:$remote",
            "connect-src $own$remote",
            "worker-src 'none'",
            "frame-src https://$APP_HOST",
            "child-src https://$APP_HOST",
            "object-src 'none'",
            "base-uri 'none'",
            "form-action 'none'",
        ).joinToString("; ")
    }

    private fun withCsp(r: WebResourceResponse, csp: String) = r.apply {
        responseHeaders = responseHeaders.orEmpty() + (CSP_HEADER to csp) + (DNS_PREFETCH_HEADER to "off")
    }

    /** 页面脚本之前要跑的：拿掉 WebRTC 与预连接；真界面放主题与文字，试跑放假的 `window.mika`。 */
    private fun documentStartScripts(manifest: MiniAppManifest, fakeBridge: Boolean, look: Look?): List<String> =
        listOfNotNull(GUARD, look?.let(::lookScript), fakeMika(manifest).takeIf { fakeBridge })

    /**
     * 主题变量放到 :root 的行内样式上（页面样式表里 :root 上的同名变量盖不过它；页面要改得写在 body 上），
     * `window.mikaStrings` 冻住。文档开始时 documentElement 可能还没有：有了再放。
     */
    internal fun lookScript(look: Look): String {
        val vars = JsonObject(look.vars.mapValues { JsonPrimitive(it.value) })
        val strings = JsonObject(look.strings.mapValues { JsonPrimitive(it.value) })
        return """
            (function () {
              var VARS = $vars;
              try { Object.defineProperty(window, 'mikaStrings', { value: Object.freeze($strings), writable: false, configurable: false }); } catch (e) {}
              function apply() {
                var el = document.documentElement;
                if (!el) return false;
                Object.keys(VARS).forEach(function (k) { el.style.setProperty(k, VARS[k]); });
                return true;
              }
              if (!apply()) {
                var mo = new MutationObserver(function () { if (apply()) mo.disconnect(); });
                mo.observe(document, { childList: true });
              }
            })();
        """.trimIndent()
    }

    /** 假的 `window.mika`：和组件库的桥同一套接口，全部返回 Promise，不碰任何库。 */
    internal fun fakeMika(manifest: MiniAppManifest): String {
        val schema = MiniAppBridge.schema(manifest)
        val kinds = buildJsonObject { manifest.actions.forEach { (name, a) -> put(name, JsonPrimitive(a.kind.name)) } }
        return """
            (function () {
              if (window.mika) return;
              var SCHEMA = $schema;
              var KINDS = $kinds;
              var errors = window.__mikaProbeErrors = [];
              function fail(code, detail) {
                errors.push(code + ': ' + detail);
                var e = new Error(code + ': ' + detail);
                e.code = code; e.detail = detail;
                return Promise.reject(e);
              }
              function done(v) { return Promise.resolve(v === undefined ? null : v); }
              window.mika = {
                run: function (action, params) {
                  var kind = KINDS[action];
                  if (!kind) return fail('no_action', String(action));
                  if (kind === 'query' || kind === 'aggregate') return done({ columns: [], rows: [], total: 0 });
                  if (kind === 'insert' || kind === 'update' || kind === 'delete') return done({ batch: 0, op: kind, rows: [] });
                  return done(null);
                },
                query: function () { return done([]); },
                schema: function () { return done(JSON.parse(JSON.stringify(SCHEMA))); },
                undo: function () { return done({ batch: 0, op: 'undo', rows: [] }); },
                onChange: function () { return function () {}; },
                ui: {
                  toast: function () { return done(null); },
                  share: function () { return done(null); },
                  openFile: function () { return done(null); },
                  pickFile: function () { return done(null); }
                }
              };
            })();
        """.trimIndent()
    }

    private fun forbidden() = WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private const val CSP_HEADER = "Content-Security-Policy"
    private const val DNS_PREFETCH_HEADER = "X-DNS-Prefetch-Control"

    /**
     * 文档开始时装好的两道防线，CSP 管不到的出口（不论声明没声明 net）：
     * - WebRTC：向随便哪个 STUN/TURN 服务器发请求也能把数据带出去；声明了 net 也不给。拿掉后页面再赋值也改不回来。
     *   页面自己加的 about:blank、srcdoc iframe 里文档开始脚本不跑，那里的窗口要在页面代码再次拿到它之前拿掉：
     *   插入、搬动的方法（appendChild、append、replaceWith、moveBefore、insertNode……）调用之前记下作为参数插进去的节点里
     *   （含文档片段、记下的影子根）的 iframe/frame，原生调用返回后逐个拿掉（搬过去的是同一批元素对象）；
     *   Range.surroundContents 搬的是 range 里已有的内容，返回后在 newParent 里找；execCommand（formatBlock、indent……
     *   也会搬动已有的 iframe）做完在整篇文档里找；innerHTML 一类的写法、document.write 写完在所在子树里找；
     *   contentWindow、contentDocument 的取值也先拿掉。页面代码也可能在原生调用里面、返回之前就跑起来，分别堵上：
     *   和框架一起插入的脚本先换成占位注释，框架拿掉后再换回去才运行；自定义元素的生命周期回调在 define 时包一层，
     *   先把顶层文档和所在文档里的框架都拿掉（包不上就不让 define）；input、focus、blur、focusin、focusout 这几个可能
     *   同步派发的事件在窗口的捕获阶段最先做同样的事，load 也是。框架换文档（srcdoc、跳转）后在 load 上再拿一次：
     *   document 上捕获阶段的监听在文档开始时最先挂上，另外每个框架自己也挂一个（影子根里的框架 load 到不了 document）。
     *   最后有 MutationObserver 兜底。拿掉的窗口里同样装好这些，从 iframe 里借来的原始方法也绕不过去。
     *   找框架、挂监听、MutationObserver 的回调都只用文档开始时取好的原生方法（localName、querySelectorAll、
     *   addEventListener、MutationRecord 的取值、Array.prototype.slice），写描述符用无原型的对象：页面改 tagName、
     *   querySelectorAll、数组方法、addEventListener、Function.prototype.call/apply、Object.defineProperty，
     *   或往 Object.prototype 上加 get/set，都不影响（`window[n]`、`frames[n]` 取到的窗口也已拿掉）。
     *   没防住的：srcdoc 文档自己的脚本在 load 之前就运行，此时那个新窗口还没拿掉（WebView 的文档开始脚本是否进 srcdoc
     *   框架未在真机确认）；从 load 之前到 load 之间，父页面也可能取到那个新窗口；`javascript:` 地址的 iframe 未核对；
     *   document.write 和框架写在一起的脚本在写的时候就运行；WebView 127 以前还有同步的变动事件（DOMNodeInserted 等）；
     *   构造函数的 prototype 是 Proxy 的自定义元素，define 读到的回调可能和包过的不是同一个。
     *   页面在 Array.prototype 上定义下标 setter 只会让 relList.add 少加（偏保守），不会多放过。
     * - 预连接：`<link rel=preconnect|dns-prefetch|prerender>` 不归 CSP 管，WebView 照样去解析域名、建 TLS 连接（真机核对过），
     *   把数据编进域名就带出去了。一个 link 进文档之前、rel 被改之前把这几个词去掉：插入方法先过一遍要插的节点
     *   （含模板内容、记下的影子根、iframe 的 srcdoc），写 HTML 字符串的地方先在惰性的 template 里解析、去掉再交出去，
     *   setAttribute、rel、relList、Attr、attributes 这几条改属性的路也先过滤。页面 HTML 里写死的 link 由 MutationObserver
     *   在页面下一段脚本之前去掉：写死的那一次连接仍会发生，但它的地址是固定的，带不出数据。
     * 用到的原生方法在文档开始时取好，页面改内建原型（Array、RegExp、WeakMap 的方法等）影响不到过滤本身。
     * 尽力而为：只有 MutationObserver 兜得住的写法（异步）在兜底之前的同一段脚本里仍可能拿到；页面 HTML 里写死的、
     * closed 的声明式影子根里的 link 与 iframe 不在这些路上。
     */
    private val GUARD = """
        (function () {
          var KEYS = ['RTCPeerConnection', 'webkitRTCPeerConnection', 'RTCDataChannel', 'RTCSessionDescription', 'RTCIceCandidate',
                      'RTCRtpSender', 'RTCRtpReceiver', 'RTCRtpTransceiver', 'RTCDtlsTransport', 'RTCIceTransport', 'RTCSctpTransport'];
          var HINT = /(^|\s)(preconnect|dns-prefetch|prerender)(?![^\s])/i;
          var LINK_TAG = /<link/i, SRCDOC = /srcdoc/i;
          var R = Reflect.apply;
          var exec = RegExp.prototype.exec;
          var toLower = String.prototype.toLowerCase;
          var wmHas = WeakMap.prototype.has, wmGet = WeakMap.prototype.get, wmSet = WeakMap.prototype.set;
          var wsHas = WeakSet.prototype.has, wsAdd = WeakSet.prototype.add;
          var gopd = Object.getOwnPropertyDescriptor, defProp = Object.defineProperty;
          var hasOwn = Object.prototype.hasOwnProperty, slice = Array.prototype.slice;
          function d(o, k) { return gopd(o, k); }
          var nodeTypeGet = d(Node.prototype, 'nodeType').get;
          var localNameGet = d(Element.prototype, 'localName').get;
          var parentGet = d(Node.prototype, 'parentNode').get, ownerDocGet = d(Node.prototype, 'ownerDocument').get;
          var rawReplace = Node.prototype.replaceChild, createComment = Document.prototype.createComment;
          var addEL = EventTarget.prototype.addEventListener, targetGet = d(Event.prototype, 'target').get;
          var MO = MutationObserver, observe = MutationObserver.prototype.observe;
          var mrType = d(MutationRecord.prototype, 'type').get, mrTarget = d(MutationRecord.prototype, 'target').get;
          var mrAdded = d(MutationRecord.prototype, 'addedNodes').get;
          // 原始的 contentWindow 取值（跨 realm 的 iframe 也能用）；下面 hook 把页面看到的那个包起来
          var cwGets = [d(HTMLIFrameElement.prototype, 'contentWindow').get];
          if (window.HTMLFrameElement) cwGets[1] = d(HTMLFrameElement.prototype, 'contentWindow').get;
          var getAttr = Element.prototype.getAttribute, setAttr = Element.prototype.setAttribute;
          var qsa = { 1: Element.prototype.querySelectorAll, 9: Document.prototype.querySelectorAll, 11: DocumentFragment.prototype.querySelectorAll };
          var nlLen = d(NodeList.prototype, 'length').get, nlItem = NodeList.prototype.item;
          var ownerGet = d(Attr.prototype, 'ownerElement').get, attrNameGet = d(Attr.prototype, 'name').get;
          var attrValue = d(Attr.prototype, 'value');
          var createEl = Document.prototype.createElement;
          var tplContent = d(HTMLTemplateElement.prototype, 'content').get;
          var inner = d(Element.prototype, 'innerHTML');
          var top = document;
          var lists = new WeakMap();   // 链接的 relList → 链接
          var maps = new WeakMap();    // 元素的 attributes → 元素
          var shadows = new WeakMap(); // 宿主 → 影子根（含 closed）
          var shadowCount = 0;
          var watched = new WeakSet();
          var sweptFns = new WeakSet(); // 包过的自定义元素回调
          var SKIP = {};
          var CE_CALLBACKS = ['connectedCallback', 'disconnectedCallback', 'adoptedCallback', 'attributeChangedCallback',
                              'connectedMoveCallback', 'formAssociatedCallback', 'formResetCallback', 'formDisabledCallback',
                              'formStateRestoreCallback'];
          // 原生 DOM 调用里面可能同步派发、让页面代码在插入方法返回之前就跑起来的事件
          var SYNC_EVENTS = ['input', 'focus', 'blur', 'focusin', 'focusout'];

          function loop(a, f) { for (var i = 0; i < a.length; i++) f(a[i]); }
          function hit(re, s) { return R(exec, re, [s]) !== null; }
          function type(n) { try { return R(nodeTypeGet, n, []); } catch (e) { return 0; } }
          function named(n, name) { return type(n) === 1 && R(localNameGet, n, []) === name; }
          function lower(v) { return R(toLower, '' + v, []); }
          function each(list, f) { var n = R(nlLen, list, []); for (var i = 0; i < n; i++) f(R(nlItem, list, [i])); }
          function cleanRel(v) { v = '' + v; return hit(HINT, v) ? '' : v; }
          function fixLink(el) { var v = R(getAttr, el, ['rel']); if (v !== null && hit(HINT, v)) R(setAttr, el, ['rel', '']); }
          function fixFrame(f) {
            var v = R(getAttr, f, ['srcdoc']);
            if (v === null) return;
            var c = cleanHtml(v);
            if (c !== v) R(setAttr, f, ['srcdoc', c]);
          }
          function strip(node) {
            var t = type(node);
            if (t !== 1 && t !== 9 && t !== 11) return;
            try {
              if (t === 1) {
                var own = R(localNameGet, node, []);
                if (own === 'link') fixLink(node);
                else if (own === 'iframe') fixFrame(node);
                else if (own === 'template') strip(R(tplContent, node, []));
              }
              var q = qsa[t];
              each(R(q, node, ['link']), fixLink);
              each(R(q, node, ['iframe[srcdoc]']), fixFrame);
              each(R(q, node, ['template']), function (el) { strip(R(tplContent, el, [])); });
              if (shadowCount) {
                if (t === 1 && R(wmHas, shadows, [node])) strip(R(wmGet, shadows, [node]));
                each(R(q, node, ['*']), function (el) { if (R(wmHas, shadows, [el])) strip(R(wmGet, shadows, [el])); });
              }
            } catch (e) {}
          }
          function cleanHtml(v) {
            var s = '' + v;
            // 标签名、属性名都不能写成字符实体：没有字面的 <link 和 srcdoc 就不会解析出预连接
            if (!hit(LINK_TAG, s) && !hit(SRCDOC, s)) return s;
            var t = R(createEl, top, ['template']);
            R(inner.set, t, [s]);
            strip(R(tplContent, t, []));
            return R(inner.get, t, []);
          }
          // 改属性：rel 去掉预连接，iframe 的 srcdoc 先过滤
          function attrValueFor(el, name, value) {
            var n = lower(name);
            if (n === 'rel' && named(el, 'link')) return cleanRel(value);
            if (n === 'srcdoc' && named(el, 'iframe')) return cleanHtml(value);
            return value;
          }
          function fixAttrNode(el, attr) {
            try {
              if (type(attr) !== 2 || !el) return;
              var v = R(attrValue.get, attr, []);
              var c = attrValueFor(el, R(attrNameGet, attr, []), v);
              if (c !== v) R(attrValue.set, attr, [c]);
            } catch (e) {}
          }

          function guard(w) {
            try { if (R(hasOwn, w, ['__mikaNoRtc'])) return; } catch (e) { return; }
            try { defProp(w, '__mikaNoRtc', { __proto__: null, value: true }); } catch (e) {}
            for (var i = 0; i < KEYS.length; i++) {
              try { defProp(w, KEYS[i], { __proto__: null, value: undefined, writable: false, configurable: false }); } catch (e) {}
            }
            hook(w);
          }
          function rawWindow(f) {
            for (var i = 0; i < cwGets.length; i++) {
              try { return R(cwGets[i], f, []); } catch (e) {}
            }
            return null;
          }
          function guardFrame(f) { try { var w = rawWindow(f); if (w) guard(w); } catch (e) {} }
          /** 框架换了文档（srcdoc、跳转）是一个新窗口：加载完再拿一次（影子根里的框架，load 事件到不了 document）。 */
          function watchFrame(f) {
            if (R(wsHas, watched, [f])) return;
            R(wsAdd, watched, [f]);
            try { R(addEL, f, ['load', function () { guardFrame(f); }]); } catch (e) {}
          }
          /** [node] 自己、子树里、记下的影子根里的 iframe/frame，记进 [L]（无原型的表，页面改不到它的写入）。 */
          function collect(node, L) {
            var t = type(node);
            if (t !== 1 && t !== 9 && t !== 11) return L;
            try {
              var q = qsa[t];
              if (t === 1) {
                var own = R(localNameGet, node, []);
                if (own === 'iframe' || own === 'frame') L[L.n++] = node;
                if (shadowCount && R(wmHas, shadows, [node])) collect(R(wmGet, shadows, [node]), L);
              }
              each(R(q, node, ['iframe,frame']), function (f) { L[L.n++] = f; });
              if (shadowCount) each(R(q, node, ['*']), function (el) { if (R(wmHas, shadows, [el])) collect(R(wmGet, shadows, [el]), L); });
            } catch (e) {}
            return L;
          }
          function list() { return { __proto__: null, n: 0 }; }
          function guardAll(L) { for (var i = 0; i < L.n; i++) { guardFrame(L[i]); watchFrame(L[i]); } }
          function frames(node) { guardAll(collect(node, list())); }
          /**
           * 页面代码可能在原生调用里面就跑起来（自定义元素回调、同步派发的事件），此时刚插进或搬动的框架还没轮到插完再拿：
           * 先把顶层文档和 [node] 所在文档里的框架都拿掉。
           */
          function sweep(node) {
            frames(top);
            try { var doc = type(node) === 9 ? node : R(ownerDocGet, node, []); if (doc && doc !== top) frames(doc); } catch (e) {}
          }
          /**
           * 和框架一起插进来的脚本（含 SVG 的）在原生插入里面就会运行，那时框架还没拿掉：先换成占位注释，框架拿掉之后再换回去，
           * 这时才运行。[from]..[to) 是真正被插进去的参数；参数本身是脚本时换掉参数，[added] 把返回值换回原来的脚本。
           */
          function holdScripts(a, from, to) {
            var H = list();
            for (var i = from; i < to && i < a.length; i++) {
              var n = a[i], t = type(n);
              if (t === 1 && R(localNameGet, n, []) === 'script') {
                var c0 = R(createComment, R(ownerDocGet, n, []) || top, ['']);
                a[i] = c0; H[H.n++] = n; H[H.n++] = c0;
                continue;
              }
              if (t !== 1 && t !== 11) continue;
              each(R(qsa[t], n, ['script']), function (s) {
                var p = R(parentGet, s, []);
                if (!p) return;
                var c = R(createComment, R(ownerDocGet, s, []) || top, ['']);
                R(rawReplace, p, [c, s]); H[H.n++] = s; H[H.n++] = c;
              });
            }
            return H;
          }
          function releaseScripts(H) {
            for (var i = 0; i < H.n; i += 2) {
              try { var p = R(parentGet, H[i + 1], []); if (p) R(rawReplace, p, [H[i], H[i + 1]]); } catch (e) {}
            }
          }
          /** 自定义元素的生命周期回调先 [sweep] 再跑；包不上（不可配置的自有属性）就不让 define。 */
          function sweepFirst(f) {
            var g = function () { sweep(this); return R(f, this, R(slice, arguments, [])); };
            R(wsAdd, sweptFns, [g]);
            return g;
          }
          function wrapCallbacks(self, a) {
            var C = a[1];
            if (typeof C !== 'function') return;
            var proto = C.prototype;
            if (!proto || (typeof proto !== 'object' && typeof proto !== 'function')) return;
            for (var i = 0; i < CE_CALLBACKS.length; i++) {
              var k = CE_CALLBACKS[i], f = proto[k];
              if (typeof f !== 'function' || R(wsHas, sweptFns, [f])) continue;
              var g = sweepFirst(f);
              try { defProp(proto, k, { __proto__: null, value: g, writable: true, configurable: true, enumerable: false }); } catch (e) {}
              if (proto[k] !== g) return SKIP;
            }
          }
          /** 包一个方法：[pre] 先过一遍参数（可改；返回 SKIP 就不调原方法、回 false），[post] 调完再看（第四个参数是 [pre] 的返回值，返回非 undefined 时换掉返回值）。 */
          function wrap(proto, name, pre, post) {
            var orig = proto && proto[name];
            if (typeof orig !== 'function') return;
            try {
              defProp(proto, name, { __proto__: null, configurable: false, writable: false, value: function () {
                var a = R(slice, arguments, []);
                var p = pre ? pre(this, a) : undefined;
                if (p === SKIP) return false;
                var r = R(orig, this, a);
                if (post) { var o = post(this, a, r, p); if (o !== undefined) r = o; }
                return r;
              } });
            } catch (e) {}
          }
          /** 包一个属性的 setter（[pre] 返回要真正写进去的值），[post] 写完再看。 */
          function wrapSet(proto, name, pre, post) {
            var p = proto && d(proto, name);
            if (!p || !p.set) return;
            try {
              defProp(proto, name, { __proto__: null, configurable: false, enumerable: p.enumerable, get: p.get, set: function (v) {
                var parent = null;
                if (post) { try { parent = R(parentGet, this, []); } catch (e) {} }
                R(p.set, this, [pre ? pre(this, v) : v]);
                if (post) post(this, parent);
              } });
            } catch (e) {}
          }
          /**
           * 插入之前：过滤 [from]..[to) 这几个要插的节点，并记下其中的框架（文档片段插完就空了，插完再找就找不到）；
           * 有框架就先扣下一起插的脚本。参考节点、被换掉的旧节点不算。
           */
          function ins(from, to) {
            return function (self, a) {
              var L = list();
              for (var i = from; i < to && i < a.length; i++) { strip(a[i]); collect(a[i], L); }
              return { __proto__: null, L: L, H: L.n ? holdScripts(a, from, to) : null };
            };
          }
          var ALL = 1e9;
          /** 插完：逐个拿掉记下的框架，再放回扣下的脚本；参数本身是脚本时把返回值换回它。 */
          function added(self, a, r, p) {
            if (!p) return;
            guardAll(p.L);
            if (!p.H) return;
            releaseScripts(p.H);
            for (var i = 0; i < p.H.n; i += 2) if (r === p.H[i + 1]) return p.H[i];
          }
          function around(self) { frames(self); try { frames(R(parentGet, self, [])); } catch (e) {} }
          function htmlAt(i) { return function (self, a) { if (a.length > i) a[i] = cleanHtml(a[i]); }; }
          function htmlAll(self, a) { for (var i = 0; i < a.length; i++) a[i] = cleanHtml(a[i]); }
          function hook(w) {
            try {
              var E = w.Element.prototype;
              // 参数就是被插、被搬的节点：插之前记下其中的框架，插完拿掉（同一批元素对象，搬过去后是新窗口）
              loop(['appendChild', 'insertBefore', 'replaceChild'], function (n) { wrap(w.Node.prototype, n, ins(0, 1), added); });
              loop(['append', 'prepend', 'after', 'before', 'replaceWith', 'replaceChildren'], function (n) { wrap(E, n, ins(0, ALL), added); });
              wrap(E, 'moveBefore', ins(0, 1), added);
              wrap(E, 'insertAdjacentElement', ins(1, 2), added);
              loop(['append', 'prepend', 'replaceChildren'], function (n) {
                wrap(w.Document.prototype, n, ins(0, ALL), added);
                wrap(w.DocumentFragment.prototype, n, ins(0, ALL), added);
              });
              wrap(w.Document.prototype, 'moveBefore', ins(0, 1), added);
              wrap(w.DocumentFragment.prototype, 'moveBefore', ins(0, 1), added);
              wrap(w.Range.prototype, 'insertNode', ins(0, 1), added);
              // surroundContents 把 range 里已有的内容搬进 newParent（不是参数）：插完在 newParent 里找
              wrap(w.Range.prototype, 'surroundContents', ins(0, 1), function (self, a, r, p) { added(self, a, r, p); frames(a[0]); });
              // 写 HTML 字符串：写完在所在子树里找
              wrap(E, 'insertAdjacentHTML', htmlAt(1), around);
              wrap(E, 'setHTMLUnsafe', htmlAt(0), around);
              if (w.ShadowRoot) wrap(w.ShadowRoot.prototype, 'setHTMLUnsafe', htmlAt(0), function (self) { frames(self); });
              loop(['write', 'writeln'], function (n) { wrap(w.Document.prototype, n, htmlAll, function (doc) { frames(doc); }); });
              // execCommand（formatBlock、indent、列表……）会把已有的 iframe 搬进新块：做完在整篇文档里找
              wrap(w.Document.prototype, 'execCommand', function (self, a) { if (lower(a[0]) === 'inserthtml' && a.length > 2) a[2] = cleanHtml(a[2]); },
                   function (self) { sweep(self); });
              loop(['innerHTML', 'outerHTML'], function (n) {
                wrapSet(E, n, function (self, v) { return cleanHtml(v); }, function (self, parent) { frames(self); frames(parent); });
              });
              if (w.ShadowRoot) wrapSet(w.ShadowRoot.prototype, 'innerHTML', function (self, v) { return cleanHtml(v); }, function (self) { frames(self); });
              // 原生调用里面跑起来的页面代码：自定义元素回调先 sweep；同步事件在窗口的捕获阶段、文档开始时最先 sweep
              if (w.CustomElementRegistry) wrap(w.CustomElementRegistry.prototype, 'define', wrapCallbacks, null);
              var wd = w.document;
              loop(SYNC_EVENTS, function (n) {
                R(addEL, w, [n, function (e) { var t = null; try { t = R(targetGet, e, []); } catch (x) {} sweep(type(t) ? t : wd); }, true]);
              });
              // 改属性的几条路
              wrap(E, 'setAttribute', function (self, a) { if (a.length > 1) { a[0] = '' + a[0]; a[1] = attrValueFor(self, a[0], a[1]); } }, null);
              wrap(E, 'setAttributeNS', function (self, a) { if (a.length > 2) { a[1] = '' + a[1]; a[2] = attrValueFor(self, a[1], a[2]); } }, null);
              loop(['setAttributeNode', 'setAttributeNodeNS'], function (n) { wrap(E, n, function (self, a) { fixAttrNode(self, a[0]); }, null); });
              loop(['setNamedItem', 'setNamedItemNS'], function (n) {
                wrap(w.NamedNodeMap.prototype, n, function (self, a) { if (R(wmHas, maps, [self])) fixAttrNode(R(wmGet, maps, [self]), a[0]); }, null);
              });
              var attrs = d(E, 'attributes');
              if (attrs && attrs.get) defProp(E, 'attributes', { __proto__: null, configurable: false, enumerable: attrs.enumerable, get: function () {
                var m = R(attrs.get, this, []); R(wmSet, maps, [m, this]); return m;
              } });
              var onAttr = function (self, v) {
                if (type(self) !== 2) return v;
                var el = R(ownerGet, self, []);
                return el ? attrValueFor(el, R(attrNameGet, self, []), v) : v;
              };
              wrapSet(w.Attr.prototype, 'value', onAttr, null);
              wrapSet(w.Node.prototype, 'nodeValue', onAttr, null);
              wrapSet(w.Node.prototype, 'textContent', onAttr, null);
              wrapSet(w.HTMLLinkElement.prototype, 'rel', function (self, v) { return cleanRel(v); }, null);
              wrapSet(w.HTMLIFrameElement.prototype, 'srcdoc', function (self, v) { return cleanHtml(v); }, null);
              var rl = d(w.HTMLLinkElement.prototype, 'relList');
              if (rl && rl.get) defProp(w.HTMLLinkElement.prototype, 'relList', { __proto__: null, configurable: false, enumerable: rl.enumerable, get: function () {
                var l = R(rl.get, this, []); R(wmSet, lists, [l, this]); return l;
              }, set: rl.set });
              var TL = w.DOMTokenList.prototype;
              function mine(l) { return R(wmHas, lists, [l]); }
              wrap(TL, 'add', function (self, a) {
                if (!mine(self)) return;
                var keep = [];
                for (var i = 0; i < a.length; i++) if (!hit(HINT, '' + a[i])) keep[keep.length] = '' + a[i];
                a.length = 0;
                for (var j = 0; j < keep.length; j++) a[j] = keep[j];
              }, null);
              wrap(TL, 'toggle', function (self, a) { if (mine(self) && hit(HINT, '' + a[0])) return SKIP; }, null);
              wrap(TL, 'replace', function (self, a) { if (mine(self) && hit(HINT, '' + a[1])) return SKIP; }, null);
              wrapSet(TL, 'value', function (self, v) { return mine(self) ? cleanRel(v) : v; }, null);
              wrap(E, 'attachShadow', null, function (self, a, root) { if (root) { R(wmSet, shadows, [self, root]); shadowCount++; } });
              loop([w.HTMLIFrameElement, w.HTMLFrameElement], function (C) {
                if (!C) return;
                var cw = d(C.prototype, 'contentWindow');
                var cd = d(C.prototype, 'contentDocument');
                if (!cw || !cw.get) return;
                defProp(C.prototype, 'contentWindow', { __proto__: null, configurable: false, enumerable: cw.enumerable, get: function () {
                  var win = R(cw.get, this, []); if (win) guard(win); return win;
                } });
                if (cd && cd.get) defProp(C.prototype, 'contentDocument', { __proto__: null, configurable: false, enumerable: cd.enumerable, get: function () {
                  var win = R(cw.get, this, []); if (win) guard(win); return R(cd.get, this, []);
                } });
              });
              // load：框架换文档后再拿一次；别的元素的 load（可能在原生调用里面同步派发）先 sweep。
              // 捕获阶段、文档开始时最先挂上，页面在 document 上 stopImmediatePropagation 也拦不住它（load 不经过 window）
              R(addEL, wd, ['load', function (e) {
                try { var t = R(targetGet, e, []); if (named(t, 'iframe') || named(t, 'frame')) guardFrame(t); else sweep(t); } catch (x) {}
              }, true]);
              // 兜底：页面 HTML 里写死的 link、上面没包到的写法。过滤列表用那个窗口自己的 Array（此时页面还没碰过它）
              var mo = new MO(function (records) {
                for (var i = 0; i < records.length; i++) {
                  try {
                    var rec = records[i];
                    if (R(mrType, rec, []) === 'attributes') { strip(R(mrTarget, rec, [])); continue; }
                    each(R(mrAdded, rec, []), function (n) { strip(n); frames(n); });
                  } catch (e) {}
                }
              });
              R(observe, mo, [w.document, { __proto__: null, childList: true, subtree: true, attributes: true, attributeFilter: new w.Array('rel', 'srcdoc') }]);
            } catch (e) {}
          }
          guard(window);
        })();
    """.trimIndent()

    private const val TAG = "MiniAppWeb"
    private const val BRIDGE_NAME = "MikaBridge"
    private const val LIB_ASSETS = "miniapp-lib"
}
