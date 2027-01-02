package com.wangzan101.mika.crossdevice

import android.app.Notification
import android.app.NotificationManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import com.ufo.galaxy.bridge.BridgeAgentRuntime
import com.ufo.galaxy.phone.FileRelay
import com.ufo.galaxy.shared.protocol.DeviceSelfDescription
import com.ufo.galaxy.shared.protocol.DeviceSelfDescription.Action
import com.ufo.galaxy.shared.protocol.DeviceSelfDescription.Effect
import com.ufo.galaxy.shared.protocol.DeviceSelfDescription.Params
import com.ufo.galaxy.shared.protocol.DeviceState
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.sandbox.Attachments
import com.wangzan101.mika.cap.sandbox.ShareExporter
import com.wangzan101.mika.channel.AndroidChannelOwnerPort
import com.wangzan101.mika.chat.ui.AttachFiles
import com.wangzan101.mika.chat.ui.ScreenCopy
import com.wangzan101.mika.core.agent.AttachmentLines
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.remote.PhoneTools
import com.wangzan101.mika.core.remote.RemoteStatus
import com.wangzan101.mika.core.remote.RemoteTaskService
import com.wangzan101.mika.core.remote.StartOutcome
import com.wangzan101.mika.core.screen.user.UserScreenMessage
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.frontdesk.DeskNotice
import com.wangzan101.mika.frontdesk.DeskNotifier
import com.wangzan101.mika.frontdesk.TaskRunDesk
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.task.TaskService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

/**
 * [CenterHost] 的安卓实现。手机能做的事不在这里另写一份:单个动作就是给电脑用的那几件工具([PhoneTools]),
 * 整件事走电脑交任务的同一条路([MikaApp.remoteTasks]),要确认、要回答的照旧在手机上问。
 */
class PhoneCenterHost(private val app: MikaApp, private val scope: CoroutineScope) : CenterHost {
    /** 电脑上的智能体在等人答的事。 */
    val questions by lazy { CenterQuestions(app) }
    private val tasks get() = app.remoteTasks.scope(OWNER)

    private val files by lazy {
        FileRelay(
            dir = File(app.filesDir, "cross-device/files"),
            base = { FileRelay.httpBase(checkNotNull(app.crossDevice.address()) { "not paired" }) },
            token = { app.crossDevice.token() },
            deviceId = app.crossDevice::deviceId,
            publish = { file, name -> runBlocking { ShareExporter(app).exportUri(Uri.fromFile(file), name) }.savedAs.also { tell(tr(R.string.cross_device_file_arrived), it) } },
            sent = { name, why -> if (why != null) tell(name, tr(R.string.cross_device_files_failed)) },
        )
    }

    private val doing = PhoneTasks { app.taskState.runs.value.map { it.goal to TaskRunDesk(app, it) } }

    private val ownerChat = OwnerChat { AndroidChannelOwnerPort(app, "computer:${UUID.randomUUID()}") }

    override fun running() = doing.running()

    // ---- 能做什么、此刻怎么样 ----

    /** 每次现取:开关、权限变了,下一次报能力就跟着变。 */
    private fun phone() = PhoneTools(
        device = app.deviceAccess.access,
        calls = app.callPort,
        miniapps = runCatching { com.wangzan101.mika.miniapp.MiniApps.get(app).port }
            .onFailure { MikaLog.w(TAG, "mini apps unavailable", it) }.getOrNull(),
    )

    override fun describe(): DeviceSelfDescription {
        val canNotify = app.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
        val tools = phone().tools.map { tool ->
            Action(tool.name, tool.description.take(DeviceSelfDescription.MAX_DESCRIPTION), when {
                tool.readOnly -> Effect.READ
                tool.name in REACHES_OTHERS -> Effect.SEND
                else -> Effect.ACT
            }, tool.schema)
        }
        val own = listOfNotNull(
            Action(NOTIFY, "Show a notification on the phone. Does not wait for a reply.", Effect.NOTIFY,
                Params.obj("text" to Params.string("What to tell the user", 1_000), "title" to Params.string("Title", 80), required = listOf("text"))).takeIf { canNotify },
            Action(SEND_FILE, "Get a file (photo, document…) from the phone. The user picks it on the phone, then it is sent to the computer.", Effect.READ,
                Params.obj("what" to Params.string("Which file is wanted, in the user's language; shown on the phone", 200))).takeIf { canNotify },
            Action(SAVE_FILE, "Save a file from the computer to the phone's Download/Galaxy folder.", Effect.ACT,
                Params.obj("path" to Params.string("Full path on the computer"), required = listOf("path"))),
            ownerChat.action(),
            Action(GET_CLIPBOARD, "Read the text on the phone's clipboard.", Effect.READ),
            Action(SET_CLIPBOARD, "Put a piece of text on the phone's clipboard.", Effect.ACT,
                Params.obj("text" to Params.string("The text"), required = listOf("text"))),
        )
        return DeviceSelfDescription(
            actions = own + doing.actions + tools,
            declares = DeviceSelfDescription.Declares(
                answersDecisions = canNotify,
                showsRequestProgress = true,
                hostsAgent = BridgeAgentRuntime.BRIDGE_VERSION,
                tailnet = if (app.crossDevice.roams) DeviceSelfDescription.Tailnet.EMBEDDED else DeviceSelfDescription.Tailnet.NONE,
            ),
            name = android.os.Build.MODEL,
            kind = "phone",
            about = "The phone runs its own agent: hand it a whole goal and it operates apps, web pages, messages and files by itself.",
        )
    }

    override fun state(): DeviceState {
        val battery = app.getSystemService(BatteryManager::class.java)
        val calling = app.getSystemService(AudioManager::class.java)?.mode?.let { it == AudioManager.MODE_IN_CALL || it == AudioManager.MODE_IN_COMMUNICATION }
        val quiet = app.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter
            ?.let { it != NotificationManager.INTERRUPTION_FILTER_ALL && it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN }
        val screenOn = app.getSystemService(PowerManager::class.java)?.isInteractive
        return DeviceState(
            battery = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }?.let { it / 100f },
            charging = battery?.isCharging,
            screenOn = screenOn,
            inCall = calling,
            interruptible = when {
                quiet == true || calling == true -> DeviceState.Interruptible.BLOCKED
                screenOn == true -> DeviceState.Interruptible.FREE
                else -> DeviceState.Interruptible.NEUTRAL
            },
        )
    }

    override suspend fun command(name: String, params: JsonObject): JsonObject = when (name) {
        NOTIFY -> {
            tell(params.str("title").ifBlank { tr(R.string.cross_device_from_computer) }, params.str("text"))
            buildJsonObject { put("shown", true) }
        }
        SAVE_FILE -> {
            val order = FileRelay.Order(params.str("transfer_id"), params.str("name"), (params["size"] as? JsonPrimitive)?.longOrNull ?: -1, params.str("sha256"))
            require(order.id.isNotBlank() && order.name.isNotBlank() && order.size >= 0) { "save_file needs transfer_id, name and size" }
            scope.launch { files.save(order) }
            buildJsonObject { put("receiving", true) }
        }
        SEND_FILE -> {
            val id = params.str("transfer_id")
            require(id.isNotBlank()) { "send_file needs transfer_id" }
            // 重连后中心会把没收齐的单子再发一遍:人选过的接着发,没选过的才再问
            if (files.holds(id)) connected() else askForFile(id, params.str("what"))
            buildJsonObject { put("waiting_for_person", true); put("note", "Asked on the phone. The file comes once the user has picked it.") }
        }
        OwnerChat.NAME -> ownerChat.send(params)
        GET_CLIPBOARD -> app.phoneData.read("clipboard", JsonObject(emptyMap())).also {
            check(it.str("text").isNotEmpty()) { it.str("note").ifBlank { "the clipboard is empty" } }
        }
        SET_CLIPBOARD -> app.phoneData.write("clipboard", JsonObject(mapOf("value" to JsonPrimitive(params.str("text"))))).let {
            // 写进去了没有,以系统收没收下为准;后台读不回来不算没写成
            if ("error" in it) it else buildJsonObject { put("copied", true) }
        }
        else -> doing.command(name, params) ?: phone().call(name, params)
    }

    /** 同一单重发一遍时换掉原来那条通知,不叠一条。 */
    private fun askForFile(transfer: String, what: String) {
        TaskService.ensureChannels(app)
        val hint = tr(R.string.cross_device_file_wanted_hint)
        val words = if (what.isBlank()) hint else "$what\n$hint"
        app.getSystemService(NotificationManager::class.java)?.notify(SEND_FILE, transfer.hashCode(),
            Notification.Builder(app, TaskService.CHANNEL_ATTENTION)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(tr(R.string.cross_device_file_wanted))
                .setContentText(words)
                .setStyle(Notification.BigTextStyle().bigText(words))
                .setContentIntent(SendFileActivity.open(app, transfer))
                .setAutoCancel(true)
                .build())
    }

    /** 人选好的那份:先留一份在手里(选的时候给的读权限过一会儿就没了),留好才返回;发在后台,断了连上接着发。 */
    suspend fun sendPicked(transfer: String, uri: Uri) {
        withContext(Dispatchers.IO) {
            val input = app.contentResolver.openInputStream(uri) ?: throw IOException("cannot open the file")
            files.keep(transfer, Attachments.nameOf(app, uri), input)
        }
        connected()
    }

    override fun connected() {
        scope.launch { files.sendAll() }
    }

    override suspend fun carry(conversation: String, text: String): Carried {
        val screens = UserScreenMessage.parse(text)
        val attached = AttachmentLines.parse(screens.words)
        if (screens.screens.isEmpty() && attached.files.isEmpty()) return Carried(text)
        val words = mutableListOf(attached.words)
        val ids = mutableListOf<String>()
        try {
            for (id in screens.screens) {
                val app = this.app.userScreens.screen(conversation, id)?.app.orEmpty()
                val image = this.app.userScreens.image(conversation, id)
                if (image == null) words += "$app: ${ScreenCopy.BLOCKED}"
                else ids += hand("screen-$app.jpg") { it.write(image) }
            }
            for ((path, _) in attached.files) ids += hand(path.substringAfterLast('/')) { out ->
                AttachFiles.copySent(this.app, conversation, path, out)
            }
        } catch (e: IOException) {
            MikaLog.w(TAG, "could not send the files to the computer", e)
            throw IOException(tr(R.string.cross_device_files_failed), e)
        }
        return Carried(words.filter(String::isNotBlank).joinToString("\n"), ids)
    }

    private suspend fun hand(name: String, write: (OutputStream) -> Unit): String = withContext(Dispatchers.IO) {
        val copy = File.createTempFile("hand", null, app.cacheDir)
        try {
            copy.outputStream().use(write)
            files.hand(copy, name)
        } finally {
            copy.delete()
        }
    }

    // ---- 整件事 ----

    override fun startGoal(taskId: String, goal: String, progress: (JsonObject) -> Unit, done: (JsonObject) -> Unit) {
        scope.launch {
            val result = try {
                // 同一个编号再交一遍(重连后补发)不会做第二次
                when (val started = tasks.start(goal, null, requestId = taskId)) {
                    is StartOutcome.Refused -> failed(started.message)
                    is StartOutcome.Started -> follow(taskId, progress)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                MikaLog.w(TAG, "could not run the goal from the computer", e)
                failed(e.message ?: e::class.simpleName.orEmpty())
            }
            done(result)
        }
    }

    private suspend fun follow(taskId: String, progress: (JsonObject) -> Unit): JsonObject {
        var told: JsonObject? = null
        while (true) {
            val task = tasks.get(taskId) ?: return failed("the task was removed on the phone")
            val now = RemoteStatus.describe(task)
            val status = now.str("status")
            if (RemoteStatus.finished(status)) return JsonObject(now + mapOf(
                "success" to JsonPrimitive(status == RemoteStatus.DONE),
                if (status == RemoteStatus.DONE) "summary" to JsonPrimitive(now.str("answer")) else "error" to JsonPrimitive(now.str("reason").ifBlank { status }),
            ))
            if (now != told) progress(now)
            told = now
            delay(POLL_MS)
        }
    }

    private fun failed(why: String) = buildJsonObject { put("success", false); put("error", why) }

    // ---- 对话 ----

    override fun currentConversation(): String? =
        app.conversations.listPage(0, 20).firstOrNull { !RemoteTaskService.isConversation(it.id) }?.id

    override fun linesAfter(conversation: String, afterMs: Long): List<SpokenLine> = app.conversations.turns(conversation)
        .filter { (it.atMs ?: 0L) > afterMs }
        .flatMap { turn ->
            val at = turn.atMs ?: 0L
            listOf(SpokenLine("user", turn.userText, at), SpokenLine("assistant", turn.outcome, at))
        }
        .filter { it.text.isNotBlank() }
        .map { it.copy(text = it.text.take(MAX_LINE)) }

    override fun arrived(conversation: String?, text: String) {
        val id = conversation ?: app.conversations.newConversation()
        write(id, "", text)
        tell(tr(R.string.cross_device_from_computer), text, id)
    }

    override fun returned(conversation: String?, lines: List<Pair<String, String>>) {
        if (lines.isEmpty()) return
        val id = conversation ?: app.conversations.newConversation()
        // 电脑只交回每句的前 500 个字,按这一段认「手机里已经有了」
        val known = app.conversations.turns(id).flatMap { listOf(it.userText, it.outcome) }.map { it.trim().take(RETURNED_LINE) }.toSet()
        var said = ""
        for ((role, text) in lines.filter { it.second.trim().take(RETURNED_LINE) !in known }) {
            if (role == "user") {
                if (said.isNotBlank()) write(id, said, "")
                said = text
            } else {
                write(id, said, text)
                said = ""
            }
        }
        if (said.isNotBlank()) write(id, said, "")
    }

    private fun write(conversation: String, said: String, answer: String) {
        app.conversations.append(conversation, Turn(userText = said, outcome = answer,
            status = if (said.isBlank()) DeskTurn.REPORT_STATUS else DeskTurn.STATUS,
            runId = DeskTurn.RUN_PREFIX + UUID.randomUUID(), atMs = System.currentTimeMillis()))
    }

    private fun tell(title: String, text: String, conversation: String? = null) =
        DeskNotifier.post(app, DeskNotice(conversation ?: currentConversation().orEmpty(), title, text, needsYou = false))

    override fun question(frame: String) = questions.onFrame(frame)


    companion object {
        private const val TAG = "MikaCrossDevice"
        /** 电脑上的智能体交来的任务记在这个归属下,和 MCP、USB 的各管各的。 */
        const val OWNER = "cross-device"
        private const val NOTIFY = "notify"
        private const val SAVE_FILE = "save_file"
        private const val SEND_FILE = "send_file"
        private const val GET_CLIPBOARD = "get_clipboard"
        private const val SET_CLIPBOARD = "set_clipboard"
        /** 做了就到了别人那里、收不回来的。 */
        private val REACHES_OTHERS = setOf("mika_call_dial", "mika_call_answer")
        private const val POLL_MS = 1_000L
        private const val MAX_LINE = 4_000
        private const val RETURNED_LINE = 500
    }
}
