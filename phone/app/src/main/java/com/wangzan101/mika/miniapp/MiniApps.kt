package com.wangzan101.mika.miniapp

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.util.Log
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.capsule.CapsuleLauncher
import com.wangzan101.mika.core.agent.ContextBuilder
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.ColType
import com.wangzan101.mika.core.miniapp.ColumnDecl
import com.wangzan101.mika.core.miniapp.DeskApps
import com.wangzan101.mika.core.miniapp.FileChange
import com.wangzan101.mika.core.miniapp.LocalMiniAppPort
import com.wangzan101.mika.core.miniapp.MiniAppEntry
import com.wangzan101.mika.core.miniapp.MiniAppIndex
import com.wangzan101.mika.core.miniapp.MiniAppJson
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import com.wangzan101.mika.core.miniapp.MiniAppMark
import com.wangzan101.mika.core.miniapp.MiniAppPort
import com.wangzan101.mika.core.miniapp.MiniAppSaver
import com.wangzan101.mika.core.miniapp.MiniAppStore
import com.wangzan101.mika.core.miniapp.RollbackResult
import com.wangzan101.mika.core.miniapp.SaveOutcome
import com.wangzan101.mika.core.miniapp.SaveRequest
import com.wangzan101.mika.core.miniapp.SqlDbChecks
import com.wangzan101.mika.core.miniapp.Suggestions
import com.wangzan101.mika.core.miniapp.TableDecl
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.memory.MemoryRuntime
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.modelFor
import com.wangzan101.mika.voice.SpeechChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.ZoneId
import java.util.UUID

/**
 * 小应用的运行时，一个进程一份：存储（`files/miniapps/`，系统 SQLite）、唯一的 [MiniAppSaver]、端口。
 * 库连接和动作引擎每次调用现从 [store] 取（回退、存新版本后会换），这里不留。
 */
class MiniApps private constructor(context: Context) {
    private val app = context.applicationContext
    private val zone: ZoneId = ZoneId.systemDefault()

    val store = MiniAppStore(File(app.filesDir, ROOT), AndroidSqlOpener, System::currentTimeMillis)

    private val _changes = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** 小应用 id → 数据版本号；打开着的界面看自己那一项变了就刷新。 */
    val changes: StateFlow<Map<String, Long>> = _changes.asStateFlow()

    // 存了新版本、回退成功后数据来源按当前清单重排（设计稿 §11.3、§11.4）；重排不成只记日志，版本照样算换了
    private val saver = MiniAppSaver(store, WebUiProbe(app), zone, onVersionChanged = ::resyncFeeds)

    /** 端口要宿主办的事；界面的桥也问它这台手机能不能跑脚本动作（不能时按钮置灰）。 */
    val host = AndroidMiniAppHost(app)

    val port = LocalMiniAppPort(store, saver, host, zone, ::onSignals)

    /** 同时到的几次信号排队起草：先后两次都按旧登记判断会重复起草。 */
    private val drafting = Mutex()

    init {
        store.onChange = { id -> _changes.update { it + (id to store.dataVersion(id)) } }
    }

    /**
     * 一次任务用的端口（见 [MiniAppTaskPort]）：和 [port] 一样，存好、写进去之后回调 [onMark]，对话页据此画卡片。
     * 接模型工具时（RunToolStage）用这个，传 `run::addMiniApp`。
     */
    fun taskPort(onMark: (MiniAppMark) -> Unit): MiniAppPort =
        MiniAppTaskPort(port, { id -> runCatching { store.entry(id)?.name }.getOrNull() }, onMark, bound = ::boundTo)

    /**
     * 对话 [conversationId] 绑定的小应用（设计稿 §11.2），前台对话和它派活开的子对话算同一个对话（见 [boundInDesk]）。
     * 开局索引后面接名片、开局预先展开 miniapp 组都按它。读盘，后台调。
     */
    fun boundTo(conversationId: String): String? {
        val conversations = (app as MikaApp).conversations
        return boundInDesk(store.list(), conversationId, conversations::deskParent)
    }

    /**
     * 小应用 [appId] 的数据来源 Run（目标 [goal]）在对话、通知里给人看的那句：数据来源的名字，现读清单
     * （见 [com.wangzan101.mika.core.miniapp.Feeds.runTitle]）；[goal] 不是数据来源的目标时为 null。读盘。
     */
    fun feedRunTitle(appId: String, goal: String): String? =
        com.wangzan101.mika.core.miniapp.Feeds.runTitle(appId, runCatching { store.manifest(appId) }.getOrNull(), goal)

    /**
     * 小应用绑定的对话（设计稿 §11.2）：「派 Mika 去办」、「改一改」、建议的「好的」都进这一个；没绑过就新开一个并绑上。
     * 判断和绑定在登记的同一把锁里，同时来的两次只绑一个。小应用不在了为 null。
     */
    fun conversationFor(appId: String): String? {
        val fresh = (app as MikaApp).conversations.newConversation()
        return try {
            store.update(appId) { e -> if (e.conversationId != null) e else e.copy(conversationId = fresh) }
            store.entry(appId)?.conversationId
        } catch (_: NoSuchElementException) {
            null
        }
    }

    /** 版本面板的「用这一版」：和保存排队（见 [MiniAppSaver.rollback]），回退成了数据来源跟着重排。读写盘，后台调。 */
    suspend fun rollback(id: String, version: Int, useSnapshot: Boolean): RollbackResult =
        saver.rollback(id, version, useSnapshot)

    /** 导入、目录下载来的小应用（[MiniAppTransfer.install]）：和保存排队，过同样的清单检查和试跑。读写盘，后台调。 */
    suspend fun install(m: MiniAppManifest, files: Map<String, ByteArray>, origin: AppOrigin, note: String): SaveOutcome =
        saver.install(m, files, origin, note)

    /** 开着的数据来源按当前版本重排、当前版本没有的关掉；失败只记日志。 */
    private fun resyncFeeds(id: String) {
        runCatching { MiniAppFeeds.resync(app, id) }
            .onSuccess { if (it.isNotEmpty()) MikaLog.w(TAG, "feeds of $id not re-planned for the new version: $it") }
            .onFailure { MikaLog.w(TAG, "re-plan feeds of $id", it) }
    }

    /**
     * 删掉小应用（管理页的「删除」，用户确认过）：撤掉它全部的计划 → 停用桌面快捷方式 → 从胶囊四格里拿下来 → 删存储。
     * 撤计划失败就整个不删（抛出）：不然计划还会以「不在了」的小应用一次次跑；快捷方式、胶囊那格失败只记日志，
     * 它们点开时本来就按「不在了」兜底。读写盘，后台调。
     */
    fun delete(id: String) {
        deleteSteps(
            removeFeeds = { MiniAppFeeds.removeAll(app, id) },
            disableShortcut = { MiniAppShortcuts.remove(app, id) },
            unpin = {
                val flags = FeatureFlags.get(app)
                val canTalk = (app as? MikaApp)?.speech?.choice?.value?.let { it != SpeechChoice.Off } ?: false
                val slots = flags.capsuleSlots()
                val next = CapsuleLauncher.unpin(slots, id, canTalk)
                if (next != slots) flags.setCapsuleSlots(next)
            },
            deleteStore = { store.delete(id) },
        )?.let { MikaLog.w(TAG, "unpin $id from the capsule", it) }
    }

    /** 把每个小应用库的 WAL 写回主库（备份、导出前）；一个失败不挡别的。 */
    fun checkpointAll() {
        store.list().forEach { e ->
            runCatching { store.db(e.id).checkpoint() }.onFailure { MikaLog.w(TAG, "checkpoint ${e.id} failed", it) }
        }
    }

    /** 备份恢复要换文件之前：关掉全部库连接（开着的连接会接着读写已经被换掉的旧文件），并且到 [restored] 之前谁也开不了库。 */
    fun releaseForRestore() = store.beginRestore()

    /**
     * 备份恢复之后（换完或换到一半失败）：放开开库，打开着的界面按盘上的库重读、重新取连接；
     * 通知监听按恢复的登记对齐。数据来源的计划（`triggers-v3.json`）和登记在同一份备份里，编号本来就对得上，不用重排。
     */
    fun restored() {
        try {
            store.endRestore()
        } finally {
            NoticeFeedListener.sync(app)
        }
    }

    /**
     * 开局上下文里的小应用索引（设计稿 §10.2）。[scope] 给了只列那一个；
     * 否则列全部，这次对话绑定了小应用时后面接它的名片。
     */
    fun index(task: String, conversationId: String, scope: String?): String? {
        val now = store.clock()
        if (scope != null) return ContextBuilder.miniAppIndex(port.list().filter { it.id == scope }, task, now)
        val bound = boundTo(conversationId)
        val lines = ContextBuilder.miniAppIndex(port.list(), task, now, bound = bound) ?: return null
        val card = bound?.let(port::card) ?: return lines
        return "$lines\n\n$card"
    }

    /**
     * 给前台的小应用清单（[MiniAppIndex.desk]）：名字和 forMika，按用户这句话 [said] 排。前台每次调模型前都要，
     * 所以只读登记、不开库数行数，清单按版本记住不重读（[DeskApps]）；一个清单读不出照样列名字。没有小应用为 null。读盘，后台调。
     */
    fun deskIndex(said: String): String? = MiniAppIndex.desk(deskApps.list(), said, store.clock())

    private val deskApps by lazy { DeskApps(store) }

    /**
     * 改进信号（设计稿 §11.5）：交出回答之后在后台起草一条建议。失败只记日志。
     * 信号里没带用户这次的话，提示里用户的话给空（核心的 [com.wangzan101.mika.core.miniapp.MiniAppPort.signals] 只传 id 和信号）。
     */
    private fun onSignals(id: String, signals: Set<String>) {
        if (signals.isEmpty()) return
        MemoryRuntime.of(app).scope.launch(Dispatchers.IO) {
            try {
                drafting.withLock { draft(id, signals) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MikaLog.w(TAG, "drafting a suggestion for $id failed", e)
            }
        }
    }

    /** 该起草的信号一起交给模型一次，只起草一条；那几种信号都记下起草时间。 */
    private suspend fun draft(id: String, signals: Set<String>) {
        val now = store.clock()
        val entry = store.entry(id) ?: return
        val todo = Suggestions.shouldDraft(entry, signals, now)
        if (todo.isEmpty()) return
        val providers = ProviderStore.get(app)
        val model = providers.modelFor(ModelRole.Light) ?: providers.modelFor(ModelRole.Main) ?: return
        val prompt = Suggestions.prompt(store.manifest(id), port.card(id).orEmpty(), todo, userWords = "")
        val reply = withTimeoutOrNull(DRAFT_TIMEOUT_MS) {
            // 提示里已经把名片和用户的话包好了，整段当一条消息发
            model.complete("", listOf(Message(Role.User, listOf(Part.Text(prompt)), Author.Mika)), emptyList())
        } ?: run {
            MikaLog.w(TAG, "drafting a suggestion for $id timed out")
            return
        }
        val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        val primary = PRIMARY.firstOrNull { it in todo } ?: todo.first()
        val suggestion = Suggestions.parse(text, primary, now, "s-" + UUID.randomUUID().toString().take(8))
            ?: run {
                MikaLog.w(TAG, "the suggestion reply for $id was unusable")
                return
            }
        store.update(id) { e ->
            val added = Suggestions.add(e, suggestion)
            added.copy(drafted = added.drafted + todo.associateWith { maxOf(added.drafted[it] ?: now, now) })
        }
    }

    /** 真机上对 [AndroidSqlOpener] 跑一遍库契约 [SqlDbChecks]（开发者菜单「小应用库自检」）；返回失败项。 */
    internal fun selfTest(): List<String> = SqlDbChecks.run(AndroidSqlOpener, File(app.cacheDir, SELF_TEST_DIR))

    /**
     * 试跑自检：一页带一条 console.error、一个引用了不存在的列的表单、没声明 net 却要联网的一张图和一个 WebSocket，
     * 试跑都应当报出来；页面窗口上、页面自己加的 iframe 里都不该拿得到 WebRTC，插进文档的 link 不该还是预连接。
     * 不符时返回说明（含试跑实际收集到的），符合时为空。
     */
    internal suspend fun probeSelfTest(): List<String> {
        val m = MiniAppManifest(
            name = "Probe self-test",
            tables = mapOf("entries" to TableDecl(mapOf("note" to ColumnDecl(ColType.text)))),
        )
        val page = """
            <!doctype html><html><head><meta charset="utf-8">
            <link rel="stylesheet" href="https://lib.mika.local/1/mika-ui.css">
            <script src="https://lib.mika.local/1/mika-ui.js"></script>
            <link rel="preconnect" href="https://example.com/" id="static-hint"></head>
            <body><mika-form table="entries" fields="nope"></mika-form>
            <mika-list query="SELECT note FROM entries"></mika-list>
            <img src="https://example.com/probe.png" alt="">
            <script>
              console.error('$PROBE_MARK');
              try { new WebSocket('wss://example.com/probe-ws'); } catch (e) { console.error('websocket threw: ' + e); }
              function leak(where, w) { try { if (w && (w.RTCPeerConnection || w.webkitRTCPeerConnection)) console.error('$RTC_LEAK ' + where); } catch (e) {} }
              leak('window', window);
              // 页面自己加的同源 iframe：各种插入写法、从 iframe 借来的原始方法
              var f = document.createElement('iframe');
              document.body.appendChild(f);
              leak('appendChild', f.contentWindow);
              var holder = document.createElement('div');
              holder.innerHTML = '<iframe></iframe>';
              document.body.appendChild(holder);
              leak('innerHTML', window.frames[window.frames.length - 1]);
              document.body.insertAdjacentHTML('beforeend', '<iframe></iframe>');
              leak('insertAdjacentHTML', window.frames[window.frames.length - 1]);
              var g = document.createElement('iframe');
              try { f.contentWindow.Node.prototype.appendChild.call(document.body, g); } catch (e) {}
              leak('borrowed', window.frames[window.frames.length - 1]);
              var h = document.createElement('iframe');
              // srcdoc 的文档换掉了插入时那个窗口：它自己的脚本里也不该拿得到
              h.srcdoc = '<script>if (window.RTCPeerConnection || window.webkitRTCPeerConnection) console.error("$RTC_LEAK srcdoc-inner")<\/script>';
              document.body.append(h);
              leak('srcdoc', window.frames[window.frames.length - 1]);
              // 预连接不归 CSP 管：几种写法插进文档的 link 都不该还带着 preconnect、dns-prefetch
              function hint(where, el) { var r = el && el.getAttribute('rel'); if (r && /preconnect|dns-prefetch/i.test(r)) console.error('$HINT_LEAK ' + where); }
              var l1 = document.createElement('link'); l1.rel = 'preconnect'; l1.href = 'https://example.com/'; document.head.appendChild(l1); hint('append', l1);
              var l2 = document.createElement('link'); document.head.appendChild(l2); l2.setAttribute('rel', 'dns-prefetch'); hint('setAttribute', l2);
              var l3 = document.createElement('link'); document.head.appendChild(l3); l3.relList.add('preconnect'); hint('relList', l3);
              holder.innerHTML = '<link rel=preconnect href=https://example.com/>'; hint('innerHTML', holder.querySelector('link'));
              hint('static', document.getElementById('static-hint'));
              // 已有的 iframe 被搬动（Range.surroundContents、execCommand）是一个新窗口；和框架一起插进来的脚本、自定义元素
              // 回调、同步派发的 input 在插入方法返回之前就运行：经 window[n] 取，这些时候都不该拿得到
              (function () {
                var ran = '';
                window.__peek = function (where) { ran += where + ' '; for (var i = 0; i < window.length; i++) leak(where + '-inside', window[i]); };
                try {
                  var before = window.length;
                  var box = document.createElement('div'); document.body.appendChild(box);
                  box.appendChild(document.createElement('iframe'));
                  var rg = document.createRange(); rg.selectNode(box.firstChild); rg.surroundContents(document.createElement('section'));
                  if (window.length !== before + 1) throw new Error('no moved frame');
                  leak('surroundContents', window[before]);
                  var fs = document.createDocumentFragment(); var sf = document.createElement('iframe'); sf.srcdoc = '<p>s</p>'; fs.appendChild(sf);
                  var sc = document.createElement('script'); sc.textContent = '__peek("script")'; fs.appendChild(sc);
                  document.body.appendChild(fs);
                  customElements.define('probe-peek', class extends HTMLElement { connectedCallback() { __peek('custom-element'); } });
                  var fc = document.createDocumentFragment(); var cf = document.createElement('iframe'); cf.srcdoc = '<p>c</p>'; fc.appendChild(cf);
                  fc.appendChild(document.createElement('probe-peek')); document.body.appendChild(fc);
                  if (ran.indexOf('script') < 0 || ran.indexOf('custom-element') < 0) throw new Error('peeks did not run: ' + ran);
                  // execCommand 没有焦点时可能什么也不做：那样就没有新窗口，下面照样查
                  var ed = document.createElement('div'); ed.contentEditable = 'true'; document.body.appendChild(ed);
                  ed.appendChild(document.createTextNode('x')); ed.appendChild(document.createElement('iframe')); ed.appendChild(document.createTextNode('y'));
                  var onInput = function () { __peek('input'); };
                  window.addEventListener('input', onInput, true);
                  ed.focus(); var sel = getSelection(); var er = document.createRange(); er.selectNodeContents(ed); sel.removeAllRanges(); sel.addRange(er);
                  document.execCommand('formatBlock', false, 'h1');
                  window.removeEventListener('input', onInput, true);
                  for (var j = before; j < window.length; j++) leak('moved', window[j]);
                } catch (e) { console.error('$MOVE_THREW: ' + e); }
              })();
              // 页面先改坏内建原型（tagName、querySelectorAll、数组方法、addEventListener、Object.prototype.get）再插 iframe，
              // 经 window[n] 取（不走包过的 contentWindow）也不该拿得到；查完马上还原，免得影响后面组件异步渲染
              (function () {
                var EP = Element.prototype, DP = Document.prototype, FP = DocumentFragment.prototype, AP = Array.prototype;
                var saved = [Object.getOwnPropertyDescriptor(EP, 'tagName'), EP.querySelectorAll, DP.querySelectorAll, FP.querySelectorAll,
                             AP.forEach, AP.concat, AP.slice, EventTarget.prototype.addEventListener];
                try {
                  Object.defineProperty(EP, 'tagName', { configurable: true, get: function () { return 'X'; } });
                  var none = function () { return document.createDocumentFragment().childNodes; };
                  EP.querySelectorAll = none; DP.querySelectorAll = none; FP.querySelectorAll = none;
                  AP.forEach = function () {}; AP.concat = function () { return []; }; AP.slice = function () { return []; };
                  EventTarget.prototype.addEventListener = function () {};
                  Object.prototype.get = function () {};
                  var before = window.length;
                  var frag = document.createDocumentFragment(); frag.appendChild(document.createElement('iframe'));
                  document.body.appendChild(frag);
                  if (window.length !== before + 1) throw new Error('no new frame');
                  var t = window[before];
                  leak('tampered', t);
                  var td = t.document; td.body.appendChild(td.createElement('iframe'));
                  if (!t[0]) throw new Error('no nested frame');
                  leak('tampered-nested', t[0]);
                } catch (e) { console.error('tampered case threw: ' + e); }
                finally {
                  delete Object.prototype.get;
                  Object.defineProperty(EP, 'tagName', saved[0]);
                  EP.querySelectorAll = saved[1]; DP.querySelectorAll = saved[2]; FP.querySelectorAll = saved[3];
                  AP.forEach = saved[4]; AP.concat = saved[5]; AP.slice = saved[6]; EventTarget.prototype.addEventListener = saved[7];
                }
              })();
            </script></body></html>
        """.trimIndent()
        val got = WebUiProbe(app).probe(m, mapOf(m.ui to page.toByteArray()))
        Log.i(TAG, "probe self-test collected: $got")
        // 要报的：页面自己的 console.error、不存在的列、没声明 net 时被挡的图片和 WebSocket；
        // 不该有的：页面窗口上、页面自己加的 iframe 里（几种插入写法、搬动之后、插入方法返回之前、改坏内建原型之后）
        // 拿得到 WebRTC；预连接还在；搬动那段、改坏那段抛错（抛了说明检查没跑完，同样算失败）
        val expected = listOf(PROBE_MARK, "no_column", "example.com/probe.png", "wss://example.com/probe-ws")
        val missing = expected.filter { e -> got.none { e in it } }
        val leaks = got.filter { RTC_LEAK in it || HINT_LEAK in it || TAMPER_THREW in it || MOVE_THREW in it }
        return if (missing.isEmpty() && leaks.isEmpty()) emptyList()
        else listOf("probe: missing $missing, WebRTC or preconnect left $leaks, collected $got")
    }

    companion object {
        private const val TAG = "MiniApps"
        private const val ROOT = "miniapps"
        private const val SELF_TEST_DIR = "miniapp-selftest"
        private const val PROBE_MARK = "probe-selftest-marker"
        private const val RTC_LEAK = "probe-selftest-rtc-reachable"
        private const val HINT_LEAK = "probe-selftest-preconnect-left"
        private const val TAMPER_THREW = "tampered case threw"
        private const val MOVE_THREW = "moved case threw"
        private const val DRAFT_TIMEOUT_MS = 60_000L

        /** 起草时当起因记下的信号：参数被拒优先于用了只读 SQL。 */
        private val PRIMARY = listOf("rejected_params", "raw_sql")

        /** 用户在场的来源（设计稿 §10.2）：开局索引列全部小应用。 */
        private val USER_PRESENT = setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Mcp)

        /**
         * 这次运行开局要不要小应用索引（设计稿 §10.2）：用户在场的来源（Ui、Channel、Mcp）要，数据来源的 Run（[scope] 不为 null）
         * 要它自己那一个；普通定时、子任务、条件检查都不要。
         */
        fun indexWanted(origin: RunOrigin, scope: String?, conditionCheck: Boolean): Boolean =
            !conditionCheck && (scope != null || origin in USER_PRESENT)

        /** 这次任务装不装小应用工具（设计稿 §10.1）：条件检查不装，其余（含子任务、定时）都装。 */
        fun toolsWanted(conditionCheck: Boolean): Boolean = !conditionCheck

        /**
         * [delete] 的几步和先后：撤计划 → 停用快捷方式 → 从胶囊拿下 → 删存储。撤计划抛出就到此为止（往外抛、什么都不删）；
         * 拿不下胶囊那格不挡删除，把错交回去让调用处记日志。快捷方式自己吞掉错。
         */
        internal fun deleteSteps(removeFeeds: () -> Unit, disableShortcut: () -> Unit, unpin: () -> Unit,
            deleteStore: () -> Unit): Throwable? {
            removeFeeds()
            disableShortcut()
            val unpinError = runCatching(unpin).exceptionOrNull()
            deleteStore()
            return unpinError
        }

        /**
         * [conversationId] 绑定的小应用：先认绑在它自己身上的；没有时认绑在同一个前台对话上的（前台对话自己、它派活开的子对话，
         * [parentOf] 给出子对话所属的前台对话），取登记里最后的（最近建立或绑定的）。
         * 前台对话里建的小应用绑在建它的那个子对话上；「改一改」打开的是它所属的前台对话，用户在那里说的话由前台再开一个新的子对话去办，
         * 那个新的子对话也是这个小应用的迭代对话。登记不改，绑定照旧记在原来那个对话上（数据来源的 Run 照旧写在那里）。
         */
        internal fun boundInDesk(entries: List<MiniAppEntry>, conversationId: String, parentOf: (String) -> String?): String? {
            entries.lastOrNull { it.conversationId == conversationId }?.let { return it.id }
            val desk = parentOf(conversationId) ?: conversationId
            return entries.lastOrNull { e -> e.conversationId?.let { (parentOf(it) ?: it) == desk } == true }?.id
        }

        @Volatile private var instance: MiniApps? = null

        fun get(context: Context): MiniApps = instance ?: synchronized(this) {
            instance ?: MiniApps(context).also { instance = it }
        }
    }
}
