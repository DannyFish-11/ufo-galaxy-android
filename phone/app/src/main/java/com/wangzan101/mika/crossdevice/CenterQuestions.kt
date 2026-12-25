package com.wangzan101.mika.crossdevice

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.os.Build
import com.ufo.galaxy.phone.DecisionBook
import com.ufo.galaxy.phone.DecisionFrames
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.ui.MainActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 电脑上的智能体要人点头、要人回答时,在手机上弹一条通知,App 开着时直接弹窗问。点哪个就原样交回哪个,没点就什么都不回
 * (电脑那边等到时限按不批准算);别处答了、撤了就收起来。点按钮要先解锁手机。
 */
class CenterQuestions(private val app: MikaApp) {
    private val book = DecisionBook()
    private val notifications get() = app.getSystemService(NotificationManager::class.java)

    private val mutableAsking = MutableStateFlow<List<DecisionFrames.Decision>>(emptyList())

    /** App 开着时直接弹出来问的那几条([ui.CenterQuestionDialog]);和通知是同一条,答一次两边都收起。 */
    val asking: StateFlow<List<DecisionFrames.Decision>> = mutableAsking.asStateFlow()

    fun onFrame(frame: String) {
        DecisionFrames.parseWithdraw(frame)?.let { id -> if (book.withdraw(id)) takeDown(id) }
        DecisionFrames.parseRequest(frame)?.let {
            if (!book.open(it, System.currentTimeMillis())) return
            mutableAsking.update { now -> now.filterNot { old -> old.decisionId == it.decisionId } + it }
            show(it)
        }
    }

    fun answer(decisionId: String, option: String?, text: String?, deadlineMs: Long = 0L) {
        takeDown(decisionId)
        val now = System.currentTimeMillis()
        if (!book.claim(decisionId, now, deadlineMs)) return
        val sent = app.crossDevice.send(DecisionFrames.humanInputFrame(app.crossDevice.deviceId(), decisionId, option, text, now).toString())
        if (!sent) MikaLog.w(TAG, "the answer could not be sent: not connected")
    }

    /** 先不答:收起弹窗,通知还在,点它再弹出来([reopen])。 */
    fun later(decisionId: String) = mutableAsking.update { now -> now.filterNot { it.decisionId == decisionId } }

    fun reopen(decisionId: String) {
        val decision = book.peek(decisionId, System.currentTimeMillis()) ?: return takeDown(decisionId)
        mutableAsking.update { now -> now.filterNot { it.decisionId == decisionId } + decision }
    }

    /** 等到这条过期就收起来;没给期限的不过期。 */
    suspend fun expire(decisionId: String) {
        delay((book.deadlineOf(decisionId) ?: return) - System.currentTimeMillis())
        if (book.peek(decisionId, System.currentTimeMillis()) == null) takeDown(decisionId)
    }

    private fun takeDown(decisionId: String) {
        later(decisionId)
        notifications?.cancel(TAG, decisionId.hashCode())
    }

    private fun show(d: DecisionFrames.Decision) {
        TaskService.ensureChannels(app)
        val deadline = book.deadlineOf(d.decisionId) ?: 0L
        val builder = Notification.Builder(app, TaskService.CHANNEL_ATTENTION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(d.title)
            .setContentText(d.summary)
            .setStyle(Notification.BigTextStyle().bigText(d.summary))
            .setContentIntent(openApp(d))
        d.timeoutMs?.let(builder::setTimeoutAfter)
        val buttons = DecisionFrames.buttons(d)
        when {
            buttons.isNotEmpty() -> buttons.forEach { builder.addAction(button(d, it, deadline)) }
            d.options.isEmpty() -> builder.addAction(writeBack(d, deadline))
            // 选项比按钮位多:点开 App 从弹窗里选
            else -> builder.addAction(Notification.Action.Builder(null, tr(R.string.cross_device_answer), openApp(d)).build())
        }
        notifications?.notify(TAG, d.decisionId.hashCode(), builder.build())
    }

    private fun button(d: DecisionFrames.Decision, option: DecisionFrames.Option, deadline: Long) =
        Notification.Action.Builder(null, option.label, intent(d, option.id, deadline, PendingIntent.FLAG_IMMUTABLE)).unlockFirst().build()

    private fun writeBack(d: DecisionFrames.Decision, deadline: Long): Notification.Action {
        val input = RemoteInput.Builder(CrossDeviceService.EXTRA_TEXT).setLabel(tr(R.string.cross_device_answer)).build()
        // 系统要把人写的字填进这个意图,所以得可改;它只发给本 App 自己的服务
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return Notification.Action.Builder(null, tr(R.string.cross_device_answer), intent(d, null, deadline, mutable)).addRemoteInput(input).unlockFirst().build()
    }

    private fun openApp(d: DecisionFrames.Decision): PendingIntent = PendingIntent.getActivity(
        app, d.decisionId.hashCode(),
        TaskService.openAppIntent(app).setIdentifier(d.decisionId).putExtra(MainActivity.EXTRA_OPEN_QUESTION, d.decisionId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun Notification.Action.Builder.unlockFirst() =
        apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAuthenticationRequired(true) }

    private fun intent(d: DecisionFrames.Decision, option: String?, deadline: Long, flag: Int): PendingIntent = PendingIntent.getService(
        app, "${d.decisionId}/$option".hashCode(),
        Intent(app, CrossDeviceService::class.java).setAction(CrossDeviceService.ACTION_ANSWER)
            .putExtra(CrossDeviceService.EXTRA_DECISION, d.decisionId)
            .putExtra(CrossDeviceService.EXTRA_OPTION, option)
            .putExtra(CrossDeviceService.EXTRA_DEADLINE, deadline),
        flag or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        const val TAG = "MikaCenterQuestion"
    }
}
