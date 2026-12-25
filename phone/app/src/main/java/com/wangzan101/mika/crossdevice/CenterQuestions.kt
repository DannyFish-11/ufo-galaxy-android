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

/**
 * 电脑上的智能体要人点头、要人回答时,在手机上弹一条带按钮的通知。点哪个就原样交回哪个,没点就什么都不回
 * (电脑那边等到时限按不批准算);别处答了、撤了就收起来。点按钮要先解锁手机。
 */
class CenterQuestions(private val app: MikaApp) {
    private val book = DecisionBook()
    private val notifications get() = app.getSystemService(NotificationManager::class.java)

    fun onFrame(frame: String) {
        DecisionFrames.parseWithdraw(frame)?.let { id -> if (book.withdraw(id)) notifications?.cancel(TAG, id.hashCode()) }
        DecisionFrames.parseRequest(frame)?.let { if (book.open(it, System.currentTimeMillis())) show(it) }
    }

    fun answer(decisionId: String, option: String?, text: String?, deadlineMs: Long) {
        notifications?.cancel(TAG, decisionId.hashCode())
        val now = System.currentTimeMillis()
        // 选项多时按钮放不下,人从候选里挑的是文字,换回它的编号
        val picked = option ?: book.peek(decisionId, now)?.options?.firstOrNull { it.label == text }?.id
        if (!book.claim(decisionId, now, deadlineMs)) return
        val sent = app.crossDevice.send(DecisionFrames.humanInputFrame(app.crossDevice.deviceId(), decisionId, picked, text.takeIf { picked == null }, now).toString())
        if (!sent) MikaLog.w(TAG, "the answer could not be sent: not connected")
    }

    private fun show(d: DecisionFrames.Decision) {
        TaskService.ensureChannels(app)
        val deadline = book.deadlineOf(d.decisionId) ?: 0L
        val builder = Notification.Builder(app, TaskService.CHANNEL_ATTENTION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(d.title)
            .setContentText(d.summary)
            .setStyle(Notification.BigTextStyle().bigText(d.summary))
            .setContentIntent(TaskService.openApp(app))
        d.timeoutMs?.let(builder::setTimeoutAfter)
        val buttons = DecisionFrames.buttons(d)
        if (buttons.isNotEmpty()) buttons.forEach { builder.addAction(button(d, it, deadline)) }
        else builder.addAction(writeBack(d, deadline))
        notifications?.notify(TAG, d.decisionId.hashCode(), builder.build())
    }

    private fun button(d: DecisionFrames.Decision, option: DecisionFrames.Option, deadline: Long) =
        Notification.Action.Builder(null, option.label, intent(d, option.id, deadline, PendingIntent.FLAG_IMMUTABLE)).unlockFirst().build()

    private fun writeBack(d: DecisionFrames.Decision, deadline: Long): Notification.Action {
        val input = RemoteInput.Builder(CrossDeviceService.EXTRA_TEXT).setLabel(tr(R.string.cross_device_answer))
            .setChoices(d.options.map { it.label }.toTypedArray()).setAllowFreeFormInput(d.options.isEmpty()).build()
        // 系统要把人写的字填进这个意图,所以得可改;它只发给本 App 自己的服务
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return Notification.Action.Builder(null, tr(R.string.cross_device_answer), intent(d, null, deadline, mutable)).addRemoteInput(input).unlockFirst().build()
    }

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
