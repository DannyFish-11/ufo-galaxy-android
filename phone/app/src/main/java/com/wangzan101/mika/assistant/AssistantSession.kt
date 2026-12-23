package com.wangzan101.mika.assistant

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.assistant.ui.AssistantPanel
import com.wangzan101.mika.cap.phone.a11y.OverlayOwners
import com.wangzan101.mika.cap.phone.a11y.applyShareChoice
import com.wangzan101.mika.capsule.CapsuleTalk
import com.wangzan101.mika.capsule.CapsuleVoice
import com.wangzan101.mika.capsule.handIn
import com.wangzan101.mika.chat.ui.screenThumbnail
import com.wangzan101.mika.core.screen.user.CapturedScreen
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.voice.HoldToTalk
import com.wangzan101.mika.voice.SpeechFailure
import com.wangzan101.mika.voice.ui.VoiceCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 面板里此刻的样子(Compose 状态,只在主线程改)。 */
internal class AssistantUi {
    /** 这一屏截下来、整理好了;没截(前台是 Mika、认不出 App)为 null。 */
    class Screen(val shot: CapturedScreen, val thumb: ImageBitmap?)

    var draft by mutableStateOf("")
    /** 还在等系统交来界面结构和截图、或在整理。 */
    var collecting by mutableStateOf(false)
    var screen by mutableStateOf<Screen?>(null)
    /** 用户点了「不附这一屏」。 */
    var attach by mutableStateOf(true)
    /** 这一屏的 App 在禁止名单里:包名和名字,等用户在面板上放行。 */
    var shareBlocked by mutableStateOf<Pair<String, String>?>(null)
    /** 面板上的一句提示(没听清、语音用不了……);[noteOpensMika] 时点它打开 Mika。 */
    var note by mutableStateOf<String?>(null)
    var noteOpensMika by mutableStateOf(false)

    fun reset(collecting: Boolean) {
        draft = ""
        this.collecting = collecting
        screen = null
        attach = true
        shareBlocked = null
        note = null
        noteOpensMika = false
    }
}

/**
 * Mika 是默认数字助理时,用户长按电源键 / 主屏幕键、从屏幕底角上滑叫出来的那一次:在系统给助手的窗口里画一个小面板
 * (不要「显示在其他应用上层」,也不靠悬浮胶囊),收下系统交来的前台界面结构和截图整理成「这一屏」([AssistScreen]),
 * 用户说一句(按住说话、点一下听写,和胶囊同一套 [CapsuleTalk])或打字,发给 Mika:和双击胶囊发屏幕走同一条路([handIn])。
 * 发出后面板收起,回答在胶囊卡片和对话里看。
 */
class AssistantSession(context: Context) : VoiceInteractionSession(context) {
    private val app get() = context.applicationContext as MikaApp
    private val owners = OverlayOwners()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val ui = AssistantUi()
    internal val talk by lazy { CapsuleTalk(context, { app.voice }, scope, ::spoken) }
    /** 这次是点一下开始听写的(说完字进输入框);按住说的松开直接发出。 */
    private var tapMode = false

    /** 这一次叫出来时系统交来的东西;[round] 每次叫出来加一,迟到的上一次的结果不算。 */
    private var round = 0
    private val states = ArrayList<AssistState>()
    private var expected = -1
    private var screenshot: Bitmap? = null
    private var screenshotArrived = false
    private var wantsAssist = false
    private var wantsScreenshot = false
    private var waiting: Job? = null
    private var building: Deferred<Unit>? = null

    override fun onCreate() {
        super.onCreate()
        owners.start()
        // 内容自己按系统栏和输入法让位(见面板的 imePadding)
        window?.window?.let {
            WindowCompat.setDecorFitsSystemWindows(it, false)
            it.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    override fun onCreateContentView(): View = ComposeView(AppLanguage.wrap(context)).apply {
        setViewTreeLifecycleOwner(owners)
        setViewTreeSavedStateRegistryOwner(owners)
        setViewTreeViewModelStoreOwner(owners)
        setContent {
            MikaTheme {
                AssistantPanel(
                    ui, talk,
                    onSend = { send(null) },
                    onDismiss = ::hide,
                    onMicTap = ::micTap,
                    onHoldStart = { begin(byTouch = true) },
                    onHoldEnd = { talk.finish(CapsuleVoice.Drop.Send) },
                    onShareChoice = ::allowShare,
                    onOpenMika = ::openMika,
                )
            }
        }
    }

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        round++
        states.clear()
        expected = -1
        screenshot = null
        screenshotArrived = false
        building = null
        wantsAssist = showFlags and SHOW_WITH_ASSIST != 0
        wantsScreenshot = showFlags and SHOW_WITH_SCREENSHOT != 0
        ui.reset(collecting = wantsAssist || wantsScreenshot)
        waiting?.cancel()
        // 系统没把东西交全(用户在系统里关了「使用屏幕上的文字」等)也不一直等
        if (ui.collecting) waiting = scope.launch {
            delay(WAIT_MS)
            build()
        }
    }

    override fun onHandleAssist(state: AssistState) {
        states += state
        expected = state.count
        collected()
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        this.screenshot = screenshot
        screenshotArrived = true
        collected()
    }

    private fun collected() {
        val assistDone = !wantsAssist || (expected >= 0 && states.size >= expected)
        val shotDone = !wantsScreenshot || screenshotArrived
        if (assistDone && shotDone) build()
    }

    /** 交来的东西整理成这一屏(在后台),好了放进面板。只整理一次。 */
    private fun build() {
        if (building != null || !ui.collecting) return
        waiting?.cancel()
        val r = round
        val st = states.toList()
        val bmp = screenshot
        building = scope.async {
            val shot = runCatching { AssistScreen.build(context, st, bmp) }
                .onFailure { MikaLog.w(TAG, "could not read the screen", it) }.getOrNull()
            if (r != round) return@async
            ui.collecting = false
            shot ?: return@async
            val thumb = withContext(Dispatchers.Default) { shot.jpeg?.let(::screenThumbnail) }
            ui.screen = AssistantUi.Screen(shot, thumb)
            val access = app.appAccess.current()
            shot.sourcePackages.firstOrNull { !access.canShare(it) }?.let { pkg ->
                ui.shareBlocked = pkg to (shot.screen.appLabel ?: pkg)
            }
        }
    }

    /** 面板上「仅允许分享屏幕」「移出禁止名单」:和胶囊截屏时弹的那一问同一套选择。 */
    private fun allowShare(choice: Int) {
        val (pkg, _) = ui.shareBlocked ?: return
        if (runCatching { applyShareChoice(choice, pkg, app.appAccess) }.getOrDefault(false)) ui.shareBlocked = null
    }

    /**
     * 发出:等这一屏整理好(还在等系统时先用已经到了的),放行了才附上;没字也没屏不发。
     * 教学中面板留着(提示由 [handIn] 给)。
     */
    private fun send(spoken: String?) {
        val words = (spoken ?: ui.draft).trim()
        scope.launch {
            if (ui.collecting) build()
            building?.await()
            val shot = ui.screen?.shot?.takeIf { ui.attach && ui.shareBlocked == null }
            if (words.isEmpty() && shot == null) return@launch
            val label = words.ifEmpty { tr(R.string.assistant_this_screen) }
            val ok = app.capsule.handIn(shot, words) { kind ->
                Toast.makeText(context, CapsuleVoice.sent(kind, label), Toast.LENGTH_SHORT).show()
            }
            if (ok) {
                ui.draft = ""
                hide()
            }
        }
    }

    private fun micTap() {
        if (talk.active && !talk.released) {
            talk.finish(CapsuleVoice.Drop.Edit)
            return
        }
        begin(byTouch = false)
        tapMode = true
    }

    private fun begin(byTouch: Boolean) {
        tapMode = false
        ui.note = null
        when (talk.begin("", byTouch)) {
            CapsuleTalk.Begin.Started -> Unit
            CapsuleTalk.Begin.NoPermission -> note(tr(R.string.capsule_voice_need_mic), opensMika = true)
            is CapsuleTalk.Begin.Unavailable -> note(tr(R.string.capsule_voice_not_ready), opensMika = true)
        }
    }

    /** 说完了:点一下听写的字接进输入框,按住说的直接发出;没听清、出错时面板上说一句(说法和胶囊一样)。 */
    private fun spoken(drop: CapsuleVoice.Drop, state: HoldToTalk.State) {
        val tapped = tapMode
        tapMode = false
        when (state) {
            is HoldToTalk.State.Done -> {
                val text = HoldToTalk.join(ui.draft.trim(), state.text)
                if (tapped || drop == CapsuleVoice.Drop.Edit) ui.draft = text else send(text)
            }
            is HoldToTalk.State.Problem -> when (val why = state.why) {
                null -> note(VoiceCopy.NO_MATCH, opensMika = false)
                SpeechFailure.NoPermission -> note(tr(R.string.capsule_voice_need_mic), opensMika = true)
                is SpeechFailure.ServiceNoPermission -> note(tr(R.string.capsule_voice_service_need_mic), opensMika = true)
                is SpeechFailure.Unavailable -> note(tr(R.string.capsule_voice_not_ready), opensMika = true)
                else -> note(VoiceCopy.failure(why), opensMika = false)
            }
            else -> Unit
        }
    }

    private fun note(text: String, opensMika: Boolean) {
        ui.note = text
        ui.noteOpensMika = opensMika
    }

    /** 打开 Mika(录音权限、语音设置在那里处理),面板收起。 */
    private fun openMika() {
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        hide()
    }

    override fun onHide() {
        talk.abort()
        waiting?.cancel()
        super.onHide()
    }

    override fun onDestroy() {
        talk.abort()
        scope.cancel()
        owners.destroy()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "MikaAssistant"
        /** 等系统交来界面结构和截图最多这么久。 */
        const val WAIT_MS = 2_500L
    }
}
