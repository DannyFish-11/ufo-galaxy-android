package com.wangzan101.mika.core.cap.phone.skydive

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.UUID

/**
 * ChatGPT Skydive(实时操作电脑)的线上协议,只有消息的样子,不碰网络。
 *
 * 一次会话:客户端带着 WebRTC offer `POST /realtime/sd`([handshakeBody]),拿回 201 和 answer;之后视频(H.264)、
 * 声音(Opus)走媒体轨,其余都在有序数据通道 `skydive_v1` 上收发 JSON:
 * - 下行:`session.created`、`input.accepted`、`computer.commands`(一串要执行的指令)、`computer.safety.*`、`error`、`closed`……
 * - 上行:`input.text.append`(文字指令)、`computer.command.results`(每条指令做完的回执)。
 * 服务端只认 macOS / Windows 两种平台,手机按 macOS 报;指令是桌面的鼠标键盘语义,由 [SkydiveDriver] 换成触屏。
 */
object SkydiveProtocol {
    const val URL = "https://chatgpt.com/realtime/sd"
    const val DATA_CHANNEL = "skydive_v1"
    const val USER_AGENT = "Skydive/1.0 (macOS) SkydiveEvents/1"
    /**
     * 官方 macOS Skydive.app 的版本号(`ChatGPT.app/Contents/Resources/Skydive.app` 的 CFBundleShortVersionString)。
     * 服务端按它放行:太旧时后来才开放的套餐(如 Plus)握手回 403,应答和「账号没有权限」一模一样。
     * 这里是内置的底;被拒时会再去 [CLIENT_VERSION_URL] 问一次有没有更新的,所以只改仓库里那个文件,装着旧版 Mika 的人也能用上。
     */
    const val CLIENT_VERSION = "26.1217.1002610"
    /** 仓库里记着当前客户端版本号的文件:`{"client_version":"…"}`。 */
    const val CLIENT_VERSION_URL = "https://raw.githubusercontent.com/wangzan101/Mika/main/docs/skydive-client.json"
    const val DEFAULT_MODEL = "sd-fast"
    const val FAST_MODEL = "sd-ultrafast"

    /**
     * 每次连上先发的一条说明(用户看不到):服务端以为这是一台 Mac,手机上有几件事和电脑不一样,不说它就会卡住。
     * 最要紧的一条:虚拟屏上点了输入框不会弹键盘、也不显示光标(键盘跟着用户的主屏走),它看不到点进去了就不敢打字。
     */
    private const val PHONE_PRIMER = "Setup note for this session (no action needed now, wait for the user's request): " +
        "the screen you see is an Android phone, not a Mac. Tap things with a single click. " +
        "After you click a text field, just type with computer.text: no on-screen keyboard and no text cursor will appear there, that is normal and the field is focused. " +
        "To send a chat message, click the app's Send button; Enter usually only inserts a new line. " +
        "To go back, click the app's back arrow at the top left or press Escape. To scroll, drag or use the scroll wheel."
    private const val WITH_LAUNCHER = " To open an app, press Cmd+Space, type its name and press Return; Home shows all apps."
    private const val WITHOUT_LAUNCHER = " There is no home screen or app search here: work in the app that is shown."

    /** [PHONE_PRIMER] 加上这块屏怎么开 App([launcher]:有没有自己的桌面页)。 */
    fun phonePrimer(launcher: Boolean): String = PHONE_PRIMER + if (launcher) WITH_LAUNCHER else WITHOUT_LAUNCHER

    /** 握手请求头(令牌、账号之外的几项)。 */
    fun headers(clientVersion: String = CLIENT_VERSION) = mapOf(
        "User-Agent" to USER_AGENT,
        "OAI-Client-Version" to clientVersion,
        "X-Skydive-Preview" to "1",
    )

    /** 版本文件里的版本号;格式不对为 null。 */
    fun parseClientVersion(body: String): String? =
        runCatching { (JSON.parseToJsonElement(body) as? JsonObject)?.str("client_version") }.getOrNull()?.takeIf { VERSION.matches(it) }

    /** 按点分的数字逐段比,[a] 比 [b] 新。 */
    fun isNewer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toLongOrNull() ?: 0 }
        val y = b.split('.').map { it.toLongOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = (x.getOrNull(i) ?: 0).compareTo(y.getOrNull(i) ?: 0)
            if (d != 0) return d > 0
        }
        return false
    }

    fun handshakeBody(offerSdp: String, model: String = DEFAULT_MODEL, reasoning: String = "low"): JsonObject = buildJsonObject {
        putJsonObject("session") {
            put("type", "skydive")
            put("model", model)
            putJsonObject("computer") {
                put("platform", "macos")
                put("reasoning_effort", reasoning)
                putJsonObject("drawing") { putJsonArray("supported") {} }
                putJsonArray("previews") {}
                putJsonObject("timing") { put("client_action_freshness", 1) }
            }
        }
        putJsonObject("transport") {
            put("type", "webrtc")
            put("sdp", offerSdp)
        }
    }

    /** 握手 201 的应答:会话 id 和 answer SDP;读不出为 null。 */
    fun parseHandshake(body: String): Pair<String, String>? {
        val root = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val id = ((root["session"] as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull ?: return null
        val sdp = ((root["transport"] as? JsonObject)?.get("sdp") as? JsonPrimitive)?.contentOrNull ?: return null
        return id to sdp
    }

    fun textAppend(text: String): String = buildJsonObject {
        put("type", "input.text.append")
        put("event_id", "event_" + UUID.randomUUID().toString().replace("-", ""))
        put("submission_id", UUID.randomUUID().toString())
        put("text", text)
        put("source", "typed")
    }.toString()

    fun results(results: List<CommandResult>): String = buildJsonObject {
        put("type", "computer.command.results")
        put("event_id", UUID.randomUUID().toString())
        put("results", buildJsonArray {
            results.forEach { r ->
                add(buildJsonObject {
                    put("command_id", r.commandId)
                    put("status", if (r.ok) "succeeded" else "failed")
                    // 服务端只认带小数的毫秒时间戳(timestamp);别的写法会报错
                    put("timestamp", r.timestampMs.toDouble())
                    if (!r.ok) put("code", r.code ?: "failed")
                })
            }
        })
    }.toString()

    /** 一条下行消息。认不出的类型给 [ServerEvent.Other],原文留着(记进运行记录,看服务端还发了什么)。 */
    fun parse(text: String): ServerEvent {
        val v = runCatching { JSON.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return ServerEvent.Other("", text)
        return when (val type = v.str("type").orEmpty()) {
            "session.created" -> ServerEvent.SessionCreated
            "input.accepted" -> ServerEvent.InputAccepted
            "computer.commands" -> ServerEvent.Commands(readyCommands(v))
            "computer.safety.started" -> ServerEvent.Safety(started = true)
            "computer.safety.finished" -> ServerEvent.Safety(started = false)
            "error" -> (v["error"] as? JsonObject).let { e ->
                ServerEvent.Error(e?.str("code") ?: v.str("code"), e?.str("message") ?: v.str("message"))
            }
            "closed" -> ServerEvent.Closed
            else -> ServerEvent.Other(type, text)
        }
    }

    /** `computer.commands` 里 op=ready 的指令(op=delta 是边想边出的预览,不执行)。 */
    private fun readyCommands(v: JsonObject): List<Pending> {
        val list = (v["updates"] as? JsonArray) ?: return emptyList()
        return list.mapNotNull { e ->
            val u = e as? JsonObject ?: return@mapNotNull null
            val op = u.str("op").orEmpty()
            if (op.isNotEmpty() && op != "ready") return@mapNotNull null
            val id = u.str("command_id") ?: return@mapNotNull null
            val cmd = u["command"] as? JsonObject ?: return@mapNotNull null
            Pending(id, command(cmd))
        }
    }

    fun command(c: JsonObject): Command = when (c.str("type")) {
        "computer.move" -> Command.Move(c.coord("x"), c.coord("y"))
        "computer.click" -> Command.Click(c.coord("x"), c.coord("y"), c.str("button"))
        "computer.double_click" -> Command.Click(c.coord("x"), c.coord("y"), c.str("button"), count = 2)
        "computer.drag" -> Command.Drag(c.coord("x"), c.coord("y"))
        "computer.release" -> Command.Release
        "computer.scroll" -> Command.Scroll(c.coord("dx"), c.coord("dy"), c.coord("x"), c.coord("y"))
        "computer.sleep" -> Command.Sleep((c["ms"] as? JsonPrimitive)?.doubleOrNull?.toLong() ?: 0)
        "computer.press", "computer.key" -> Command.Press(c.key())
        "computer.hotkey" -> Command.Hotkey(c.key())
        "computer.hold" -> Command.Hold(c.key())
        "computer.text", "computer.type" -> Command.Text(c.str("text").orEmpty())
        "computer.stop" -> Command.Stop
        "computer.wait" -> Command.Wait
        "computer.long_press" -> Command.LongPress(c.coord("x"), c.coord("y"), (c["ms"] as? JsonPrimitive)?.longOrNull)
        "computer.back" -> Command.Key("back")
        "computer.home" -> Command.Key("home")
        else -> Command.Unknown(c.str("type").orEmpty())
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    /** 按哪个键:有名字的键在 key 里(「cmd」「tab」),打得出来的字符在 character 里(「a」)。 */
    private fun JsonObject.key(): String = str("key") ?: str("character") ?: str("name") ?: str("keys").orEmpty()

    /** 坐标三种写法:`{"absolute":n}`、`{"relative":n}`、直接一个数(绝对)。 */
    private fun JsonObject.coord(key: String): Coord? = when (val e: JsonElement? = this[key]) {
        is JsonPrimitive -> e.doubleOrNull?.let { Coord(it, relative = false) }
        is JsonObject -> (e["absolute"] as? JsonPrimitive)?.doubleOrNull?.let { Coord(it, false) }
            ?: (e["relative"] as? JsonPrimitive)?.doubleOrNull?.let { Coord(it, true) }
        else -> null
    }

    private val JSON = Json { ignoreUnknownKeys = true }
    private val VERSION = Regex("""\d{1,9}(\.\d{1,9}){1,3}""")
}

/** 一个坐标分量:视频画面上的像素;[relative] 时是相对当前光标挪多少。 */
data class Coord(val value: Double, val relative: Boolean)

/** 服务端要执行的一条指令和它的 id(回执按 id 对)。 */
data class Pending(val id: String, val command: Command)

sealed interface Command {
    data class Move(val x: Coord?, val y: Coord?) : Command
    data class Click(val x: Coord?, val y: Coord?, val button: String?, val count: Int = 1) : Command
    data class Drag(val x: Coord?, val y: Coord?) : Command
    /** 松开:鼠标左键和按住的键都是它。 */
    data object Release : Command
    /** 按住一个键,到 [Release] 为止;组合键就是 hold cmd、press a、release。 */
    data class Hold(val key: String) : Command
    data class Scroll(val dx: Coord?, val dy: Coord?, val x: Coord?, val y: Coord?) : Command
    data class Sleep(val ms: Long) : Command
    data class Press(val key: String) : Command
    data class Text(val text: String) : Command
    data class LongPress(val x: Coord?, val y: Coord?, val ms: Long?) : Command
    /** Mac 的系统快捷键,按名字给:真机上见过 spotlight。 */
    data class Hotkey(val name: String) : Command
    /** 系统键:back、home。 */
    data class Key(val name: String) : Command
    /** 模型认为做完了。 */
    data object Stop : Command
    /** 等画面变化,本地什么都不做。 */
    data object Wait : Command
    data class Unknown(val type: String) : Command
}

data class CommandResult(val commandId: String, val ok: Boolean, val timestampMs: Long, val code: String? = null)

sealed interface ServerEvent {
    data object SessionCreated : ServerEvent
    data object InputAccepted : ServerEvent
    data class Commands(val commands: List<Pending>) : ServerEvent
    data class Safety(val started: Boolean) : ServerEvent
    data class Error(val code: String?, val message: String?) : ServerEvent
    data object Closed : ServerEvent
    data class Other(val type: String, val raw: String) : ServerEvent
}
