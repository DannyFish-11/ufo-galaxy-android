package com.wangzan101.mika.task

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.tr
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.channel.ownerNoticePeer
import com.wangzan101.mika.channel.pushToOwnerChannel
import com.wangzan101.mika.channel.sendOwnerNotice
import com.wangzan101.mika.core.run.DeliveryState
import com.wangzan101.mika.core.trigger.TriggerStore
import com.wangzan101.mika.settings.SystemPermissions
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.ui.MainActivity
import com.wangzan101.mika.core.trigger.Scheduled
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerEngine
import com.wangzan101.mika.core.trigger.ConditionOutcome
import com.wangzan101.mika.core.trigger.TriggerSnapshot
import com.wangzan101.mika.core.trigger.TriggerWindow
import com.wangzan101.mika.core.trigger.TriggerWindowState
import com.wangzan101.mika.core.trigger.rescheduledTo
import com.wangzan101.mika.core.trigger.reopenedIfRanAndMoved
import com.wangzan101.mika.core.trigger.EditedSchedule
import com.wangzan101.mika.core.trigger.afterCheck
import com.wangzan101.mika.core.trigger.conditionCheckGoal
import com.wangzan101.mika.core.trigger.revertFire
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunPhase
import com.wangzan101.mika.core.run.StoredRun
import com.wangzan101.mika.core.run.neverStartedScheduled
import java.io.File
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** 固定提醒只写对话和投递账本,编号用于去重、更新回执,没有任务运行记录。 */
internal const val REMINDER_RUN_PREFIX = "reminder:"
/** 定时任务「未能启动」「结果待确认」的说明轮同样只是写进对话的编号,下面没有运行记录。 */
internal const val SCHEDULE_FAILED_RUN_PREFIX = "schedule-failed:"
internal const val SCHEDULE_UNCERTAIN_RUN_PREFIX = "schedule-uncertain:"

/** 安卓闹钟的薄壳；时间与去重由持久化 TriggerStore 决定，闹钟广播可以重复来。 */
object TriggerRuntime {
    private var recovered = false
    /** 存下并布置闹钟;系统没准许准时闹钟(到点可能不准时或起不来)时引导用户去开一次,结果里照实说有没有提示到。 */
    @Synchronized fun schedule(context: Context, definition: TriggerDefinition, original: TriggerDefinition? = null): Scheduled {
        val store = store(context)
        if (original != null) check(store.edit(definition, original)) { tr(R.string.trigger_deleted) }
        else store.upsert(definition)
        engine(context, store).rearm(System.currentTimeMillis())
        val granted = canScheduleExactly(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // 只有通知真的发出去了才算提示过;没发出去下次再试
        val notified = ExactAlarmGuide.shouldPrompt(granted, prefs.getBoolean(PROMPTED, false)) && promptExactAlarm(context)
        if (notified) prefs.edit().putBoolean(PROMPTED, true).apply()
        return Scheduled(granted, notified, reminderNotificationsBlocked =
            definition.reminderText != null && !reminderNotificationsOn(context))
    }

    /** 模型编辑仍限本对话；在同一锁内复核后保存，不能把已删除或换了归属的计划写回来。 */
    @Synchronized fun edit(context: Context, threadId: String, id: String,
        change: (TriggerDefinition) -> TriggerDefinition): EditedSchedule? {
        val current = store(context).get(id)?.takeIf { it.threadId == threadId } ?: return null
        val plan = change(current).reopenedIfRanAndMoved(current, store(context).windows())
        if (plan.id != id || plan.threadId != threadId) return null
        return EditedSchedule(plan, schedule(context, plan, original = current))
    }

    /** 系统的「闹钟和提醒」授权页(安卓 12 起)。 */
    fun exactAlarmSettings(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** 第一次没有权限就建了定时任务:发一条通知,点开就是授权页(任务在后台跑,不直接跳页面)。返回通知有没有发出去。 */
    private fun promptExactAlarm(context: Context): Boolean {
        val notifications = context.getSystemService(NotificationManager::class.java)
        if (!notifications.areNotificationsEnabled()) return false
        TaskService.ensureChannels(context)
        val open = PendingIntent.getActivity(context, PROMPTED.hashCode(), exactAlarmSettings(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return runCatching { notifications.notify(PROMPTED.hashCode(), Notification.Builder(context, TaskService.CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(ExactAlarmGuide.TITLE)
            .setContentText(ExactAlarmGuide.BODY).setStyle(Notification.BigTextStyle().bigText(ExactAlarmGuide.BODY))
            .setContentIntent(open).setAutoCancel(true).build()) }
            .onFailure { MikaLog.w("MikaTrigger", "exact alarm prompt failed", it) }.isSuccess
    }

    @Synchronized fun rearm(context: Context) {
        engine(context, store(context)).rearm(System.currentTimeMillis())
    }

    @Synchronized fun fire(context: Context) {
        engine(context, store(context)).fire(System.currentTimeMillis())
    }

    /** 设备时区变化后,跟随旧设备时区的当地时间计划重算到新时区;显式钉了其他时区的不动。没有基线(首次使用)就只记下当前时区。 */
    @Synchronized fun syncTimeZone(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = ZoneId.systemDefault().id
        val previous = prefs.getString(KEY_DEVICE_ZONE, null)
        prefs.edit().putString(KEY_DEVICE_ZONE, current).apply()
        if (previous == null || previous == current) return
        engine(context, store(context)).rezone(System.currentTimeMillis(), previous, ZoneId.of(current))
    }

    @Synchronized fun delivered(context: Context, key: String) {
        val store = store(context)
        store.mark(key, TriggerWindowState.Delivered)
        store.retireDeliveredOneShots()
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun actionFailed(context: Context, key: String, reason: String) {
        val store = store(context)
        if (store.windows().none { it.key == key }) return
        if (store.mark(key, TriggerWindowState.Failed, reason.take(160))) finishQueuedRuns(context, key)
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun interrupted(context: Context, key: String, reason: String) {
        val store = store(context)
        if (!store.mark(key, TriggerWindowState.Unknown, reason)) return
        store.windows().firstOrNull { it.key == key }?.let { window ->
            store.get(window.triggerId)?.let { trigger ->
                if (!hasSavedResult(context, key)) runCatching { reportUncertain(context, trigger, key) }
                    .onFailure { MikaLog.w("MikaTrigger", "could not report interrupted task", it) }
            }
        }
        engine(context, store).rearm(System.currentTimeMillis())
    }

    /** The service can stop after a result is persisted while outcome judging still runs in the app scope. */
    @Synchronized fun recoverAfterServiceStop(context: Context) {
        val store = store(context)
        recoverActive(context, store, "task service stopped before result confirmation")
        rearm(context)
    }

    @Synchronized fun checked(context: Context, key: String, goal: String, threadId: String, outcome: ConditionOutcome) {
        val store = store(context)
        val window = store.windows().firstOrNull { it.key == key && it.state == TriggerWindowState.Dispatched } ?: return
        if (outcome is ConditionOutcome.Error) {
            store.mark(window.key, TriggerWindowState.Failed, outcome.reason)
            return
        }
        outcome as ConditionOutcome.Checked
        val trigger = store.get(window.triggerId) ?: return
        val decision = trigger.afterCheck(outcome, System.currentTimeMillis(), slotMs = window.dueAtMs)
        store.upsert(decision.next)
        if (!decision.fire) {
            store.mark(window.key, TriggerWindowState.Skipped, decision.reason)
            return
        }
        store.mark(window.key, TriggerWindowState.ActionDispatched)
        try { startTrigger(context, trigger, key, checking = false, goal = goal, threadId = threadId) }
        catch (e: Exception) { reportStartFailure(context, store, trigger, window.key, e, before = trigger) }
    }

    @Synchronized fun list(context: Context): List<TriggerDefinition> = store(context).all()

    /** 这个计划在 [key] 这一次之前接连失败了几次,见 [com.wangzan101.mika.core.trigger.failureStreakBefore]。 */
    @Synchronized fun failureStreakBefore(context: Context, key: String): Int = com.wangzan101.mika.core.trigger.failureStreakBefore(store(context).windows(), key)

    fun canScheduleExactly(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    @Synchronized fun snapshot(context: Context): TriggerSnapshot = store(context).let {
        TriggerSnapshot(it.all(), it.windows())
    }

    /** 暂停或恢复;改不了(没有这个计划、恢复跑过的一次性计划)时返回 false,见 [TriggerEngine.setEnabled]。 */
    @Synchronized fun setEnabled(context: Context, id: String, enabled: Boolean): Boolean =
        store(context).let { engine(context, it).setEnabled(id, enabled, System.currentTimeMillis()) }

    @Synchronized fun remove(context: Context, id: String) {
        val store = store(context)
        store.remove(id)
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun reschedule(context: Context, id: String, nextAtMs: Long) {
        val store = store(context)
        store.get(id)?.let { trigger ->
            store.upsert(trigger.rescheduledTo(nextAtMs, store.windows()))
        }
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun runNow(context: Context, id: String) {
        val store = store(context)
        val trigger = store.get(id) ?: error(tr(R.string.trigger_deleted))
        val window = store.claimNow(id, System.currentTimeMillis()) ?: error(tr(R.string.trigger_busy))
        try {
            if (trigger.reminderText != null) deliverReminder(context, store, trigger, window.key)
            else startTrigger(context, trigger, window.key)
            store.mark(window.key, TriggerWindowState.Dispatched)
        } catch (e: Exception) {
            reportStartFailure(context, store, trigger, window.key, e)
            throw e
        } finally {
            engine(context, store).rearm(System.currentTimeMillis())
        }
    }

    private fun store(context: Context): FileTriggerStore {
        val store = FileTriggerStore(File(context.filesDir, "triggers-v3.json"))
        if (!recovered) {
            recoverActive(context, store, "process restarted before result was confirmed")
            recovered = true
        }
        return store
    }

    private fun recoverActive(context: Context, store: FileTriggerStore, reason: String) {
        val app = context.applicationContext as MikaApp
        val runs = app.runStore.all()
        val active = store.windows().filter { it.state in setOf(
            TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched,
        ) }
        val activeKeys = active.mapTo(mutableSetOf()) { it.key }
        // 窗口已记终态后进程退出时，补收尾还没来得及结束的排队记录。
        runs.filter { it.neverStartedScheduled && it.triggerWindowKey !in activeKeys }
            .forEach { run -> runCatching { app.runStore.save(run.copy(phase = RunPhase.Ended)) } }
        active.forEach { window ->
            val trigger = store.get(window.triggerId)
            when {
                window.key in sendingReminders -> Unit // 任务服务停止不影响应用作用域里正在投递的提醒
                trigger?.reminderText != null && window.state == TriggerWindowState.Dispatched -> {
                    // 上个进程可能已经发出,不能按当前绑定的渠道重发。
                    store.mark(window.key, TriggerWindowState.Unknown)
                }
                trigger?.reminderText != null -> runCatching { deliverReminder(context, store, trigger, window.key) }
                    .onFailure { error -> store.mark(window.key, TriggerWindowState.Unknown, error::class.simpleName) }
                // 这一次的任务还没登记(只有交接记录)或还在排队、一次都没开始执行:重新派发,当它还在排队;不写「结果待确认」,也不提示去核实
                trigger != null && neverStartedScheduledRun(runs, window.key) != null ->
                    restartQueued(context, store, trigger, window)
                else -> {
                    if (store.mark(window.key, TriggerWindowState.Unknown, reason)) finishQueuedRuns(context, window.key)
                    if (trigger != null && !hasSavedResult(context, window.key))
                        runCatching { reportUncertain(context, trigger, window.key) }
                            .onFailure { error -> MikaLog.w("MikaTrigger", "could not report recovered task", error) }
                }
            }
        }
    }

    /**
     * 这个时段派出去的任务一次都没开始执行(派出后任务服务还没登记、或它还排着队时进程被回收/重启,或排着队时任务服务没了):按原来的时段重新派发,当它还在排队。
     * 重派照常先留交接记录([startTrigger]),旧记录由它替下;派不出去时按「未能启动」交代(窗口记 Failed),
     * 不写成「结果待确认」,也不把窗口留在进行中(留着的话 claimDue/claimNow 会一直跳过这个计划)。
     */
    private fun restartQueued(context: Context, store: FileTriggerStore, trigger: TriggerDefinition, window: TriggerWindow) {
        // 条件计划在检查阶段派的是只读检查;检查通过后的动作那一次按 ActionDispatched 认
        val checking = window.state != TriggerWindowState.ActionDispatched
        try {
            startTrigger(context, trigger, window.key, checking)
        } catch (error: Exception) {
            runCatching { reportStartFailure(context, store, trigger, window.key, error) }
                .onFailure { failure -> MikaLog.w("MikaTrigger", "could not report restart failure", failure) }
            return
        }
        // 派发前已记过账(Claimed)的,这次派出去了,和 TriggerEngine.fire 一样记成已派出
        if (window.state == TriggerWindowState.Claimed) runCatching { store.mark(window.key, TriggerWindowState.Dispatched) }
    }

    /**
     * 按计划把 [key] 这一次交给任务服务;[checking] 时条件计划先派只读检查(没有条件的计划两者一样)。
     * 到点、立即执行、重启后重派、条件通过后的动作都经这里:先在运行账本留交接记录([triggerHandoff]),再发给任务服务,
     * 派发和登记之间进程被杀时,恢复能认出这一次还没开始。
     */
    private fun startTrigger(context: Context, trigger: TriggerDefinition, key: String, checking: Boolean = true,
        goal: String = trigger.goal, threadId: String = trigger.threadId) {
        (context.applicationContext as MikaApp).runStore.save(
            triggerHandoff(key, threadId, goal, ConversationStore.shared(context).epoch(threadId)))
        TaskService.startTrigger(context, goal, threadId, key,
            if (checking) trigger.conditionCheckGoal(ZoneId.systemDefault()) else null,
            if (checking) trigger.conditionGoal else null,
            trigger.preauthorizedCallNumber, trigger.miniappId, trigger.miniappFeed, trigger.channelPeer)
    }

    private fun engine(context: Context, store: FileTriggerStore) = TriggerEngine(store,
        { at -> arm(context, at) }, isIdle = { !((context.applicationContext as MikaApp).taskState.busy.value) }) { trigger, window ->
            if (trigger.reminderText != null) deliverReminder(context, store, trigger, window.key)
            else try { startTrigger(context, trigger, window.key) }
                catch (e: Exception) { reportStartFailure(context, store, trigger, window.key, e); throw e }
        }

    private val sendingReminders = mutableSetOf<String>()

    private fun deliverReminder(context: Context, store: FileTriggerStore, trigger: TriggerDefinition, key: String) {
        val text = trigger.reminderText ?: return
        val app = context.applicationContext as MikaApp
        val conversations = ConversationStore.shared(context)
        val epoch = conversations.epoch(trigger.threadId)
        val posted = notifyLocal(context, trigger.threadId, key, tr(R.string.trigger_reminder), text)
        if (posted) {
            recordReminder(store, conversations, trigger, key, epoch, DeliveryState.Delivered)
            pushToOwnerChannel(app, REMINDER_RUN_PREFIX + key, text, trigger.channelPeer)
            return
        }
        val peer = app.ownerNoticePeer(trigger.channelPeer)
        if (peer == null) {
            recordReminder(store, conversations, trigger, key, epoch, DeliveryState.Failed)
            return
        }
        // 只有渠道能送达。网络请求在锁外执行,结束后从磁盘重读,保留其间的编辑和其他计划。
        // 在离开闹钟广播前先存下提醒,进程中断也有可读的内容,但不声称已经送达。
        recordReminder(store, conversations, trigger, key, epoch, DeliveryState.Pending)
        sendingReminders.add(key)
        app.appScope.launch {
            val result = runCatching { app.channels.sendOwnerNotice(app.outbox, REMINDER_RUN_PREFIX + key, text, peer) }
                .getOrDefault(DeliveryState.Uncertain)
            runCatching {
                synchronized(TriggerRuntime) {
                    sendingReminders.remove(key)
                    val current = store(app)
                    if (current.windows().any { it.key == key && it.state == TriggerWindowState.Dispatched }) {
                        recordReminder(current, conversations, trigger, key, epoch, result)
                        engine(app, current).rearm(System.currentTimeMillis())
                    }
                }
            }.onFailure { MikaLog.w("MikaTrigger", "could not record reminder delivery", it) }
        }
    }

    private fun reportStartFailure(context: Context, store: FileTriggerStore, trigger: TriggerDefinition,
        key: String, error: Exception, before: TriggerDefinition? = null) {
        val message = tr(R.string.trigger_not_started_body)
        MikaLog.w("MikaTrigger", "scheduled task could not start", error)
        if (store.mark(key, TriggerWindowState.Failed, tr(R.string.trigger_start_failed))) finishQueuedRuns(context, key)
        if (before != null) store.get(trigger.id)?.let { store.upsert(it.revertFire(before)) }
        val conversations = ConversationStore.shared(context)
        val runId = SCHEDULE_FAILED_RUN_PREFIX + key
        if (conversations.turns(trigger.threadId).none { it.runId == runId }) {
            conversations.append(trigger.threadId, Turn(trigger.goal, message, "failed", runId = runId))
        }
        notifyLocal(context, trigger.threadId, key, tr(R.string.trigger_not_started), message)
    }

    private fun finishQueuedRuns(context: Context, key: String) {
        val runs = (context.applicationContext as MikaApp).runStore
        runs.all().filter { it.triggerWindowKey == key && it.neverStartedScheduled }.forEach { queued ->
            runCatching { runs.save(queued.copy(phase = RunPhase.Ended)) }
                .onFailure { error -> MikaLog.w("MikaTrigger", "could not close queued run", error) }
        }
    }

    private fun hasSavedResult(context: Context, key: String): Boolean =
        (context.applicationContext as MikaApp).runStore.all().any {
            it.triggerWindowKey == key && it.reply != null
        }

    private fun reportUncertain(context: Context, trigger: TriggerDefinition, key: String) {
        val message = tr(R.string.trigger_interrupted_body)
        val conversations = ConversationStore.shared(context)
        val runs = (context.applicationContext as MikaApp).runStore.all()
        writeUncertainTurn(runs, conversations, trigger.threadId, trigger.goal, message, key)
        notifyLocal(context, trigger.threadId, key, tr(R.string.trigger_unconfirmed), message)
    }

    private fun notifyLocal(context: Context, threadId: String, key: String, title: String, text: String): Boolean = runCatching {
        val notifications = context.getSystemService(NotificationManager::class.java)
        TaskService.ensureChannels(context)
        if (!reminderNotificationsOn(context)) return false
        val open = PendingIntent.getActivity(context, key.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_CONVERSATION, threadId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        notifications.notify(key.hashCode(), Notification.Builder(context, TaskService.CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title)
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build())
    }.onFailure { MikaLog.w("MikaTrigger", "reminder notification failed", it) }.isSuccess

    private fun arm(context: Context, atMs: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, TriggerAlarmReceiver::class.java).setAction(ACTION)
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        alarms.cancel(pending)
        val at = atMs
        if (at != null) {
            if (canScheduleExactly(context)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    private const val ACTION = "com.wangzan101.mika.task.TRIGGER_ALARM"
    private const val PREFS = "triggers"
    private const val PROMPTED = "exact_alarm_prompted"
    private const val KEY_DEVICE_ZONE = "device_timezone"
}

/** 建立计划前频道可能还没创建。已有频道被单独关闭时,系统也会静默丢弃通知。 */
internal fun reminderNotificationsOn(context: Context): Boolean {
    if (!SystemPermissions.notificationsOn(context)) return false
    val manager = context.getSystemService(NotificationManager::class.java)
    val channel = manager.getNotificationChannel(TaskService.CHANNEL_RESULT) ?: return true
    return channel.importance != NotificationManager.IMPORTANCE_NONE &&
        channel.group?.let { manager.getNotificationChannelGroup(it)?.isBlocked } != true
}

internal fun recordReminder(
    store: TriggerStore, conversations: ConversationStore, trigger: TriggerDefinition, key: String, epoch: Long,
    result: DeliveryState,
) {
    val text = requireNotNull(trigger.reminderText)
    val state = when (result) {
        DeliveryState.Pending -> TriggerWindowState.Dispatched
        DeliveryState.Delivered -> TriggerWindowState.Delivered
        DeliveryState.Failed -> TriggerWindowState.Failed
        else -> TriggerWindowState.Unknown
    }
    val reason = when (state) {
        TriggerWindowState.Delivered -> null
        TriggerWindowState.Failed -> tr(R.string.reminder_not_delivered)
        else -> tr(R.string.trigger_unconfirmed)
    }
    val runId = REMINDER_RUN_PREFIX + key
    val status = when (state) {
        TriggerWindowState.Delivered -> "succeeded"
        TriggerWindowState.Failed -> "failed"
        else -> "unverified"
    }
    val outcome = reason?.let { "$it\n$text" } ?: text
    val existing = conversations.turns(trigger.threadId).firstOrNull { it.runId == runId }
    if (existing == null) {
        conversations.append(trigger.threadId, Turn(trigger.goal, outcome, status, runId = runId), runEpoch = epoch)
    } else if (existing.status == "unverified" && result != DeliveryState.Pending) {
        conversations.updateTurn(trigger.threadId, runId) { it.copy(outcome = outcome, status = status) }
    }
    store.mark(key, state, reason)
    if (state == TriggerWindowState.Delivered) store.retireDeliveredOneShots()
}

/**
 * 派给任务服务之前留下的交接记录:排队、带时段编号,和排着队的定时运行一样算「还没开始」([neverStartedScheduled])。
 * 任务服务登记新运行时在同一次写入里替下它(见 [com.wangzan101.mika.core.run.RunStore.save]);
 * 进程在派发和登记之间被杀,恢复时据此按排队重新派发,不当成「结果待确认」。窗口记终态时由 finishQueuedRuns 收尾。
 */
internal fun triggerHandoff(key: String, threadId: String, goal: String, epoch: Long): StoredRun =
    StoredRun(RunId("trigger-handoff:$key"), threadId, goal, RunPhase.Queued, triggerWindowKey = key, epoch = epoch)

/**
 * 这个时段派出去的那次运行是不是还在排队、一次都没开始执行:是的话重启后重新派发,不当成结果不明。
 * 已经开跑、被善后标成中断的运行,或者账本里根本没有这次运行,都按原来的方式交代。
 */
internal fun neverStartedScheduledRun(runs: List<StoredRun>, windowKey: String): StoredRun? =
    runs.firstOrNull { it.triggerWindowKey == windowKey && it.neverStartedScheduled }

/**
 * 把定时运行「结果不明」写进对话,带上这次运行创建时的对话代次(见 [StoredRun.epoch]):
 * 对话在运行期间被删过时代次已经加一,这次补写会被 [ConversationStore.append] 丢弃,不把已删的对话写回来。
 * 账本里没有这次运行(旧版本留下的记录)时为 null,和以前一样照写;已经有这条提示的不重复写。
 */
internal fun writeUncertainTurn(
    runs: List<StoredRun>,
    conversations: ConversationStore,
    threadId: String,
    goal: String,
    message: String,
    key: String,
) {
    val runId = SCHEDULE_UNCERTAIN_RUN_PREFIX + key
    if (conversations.turns(threadId).any { it.runId == runId }) return
    val epoch = runs.lastOrNull { it.triggerWindowKey == key }?.epoch
    conversations.append(threadId, Turn(goal, message, "unverified", runId = runId), runEpoch = epoch)
}

/** 准时闹钟权限的引导:没开时只主动提醒一次,之后在定时任务页一直写明。 */
object ExactAlarmGuide {
    val TITLE: String get() = tr(R.string.trigger_alarm_title)
    val BODY: String get() = tr(R.string.trigger_alarm_body)

    fun shouldPrompt(granted: Boolean, prompted: Boolean): Boolean = !granted && !prompted
}

/** 闹钟广播的 goAsync 期间系统替 App 撑着 CPU;派发到任务服务那一段由 [TriggerHandoffWake] 接着撑。 */
class TriggerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.wangzan101.mika.task.TRIGGER_ALARM") return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { TriggerRuntime.fire(context.applicationContext) }
            catch (e: Exception) { MikaLog.e("MikaTrigger", "alarm dispatch failed", e) }
            finally { pending.finish() }
        }
    }
}
