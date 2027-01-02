package com.wangzan101.mika.crossdevice

import com.ufo.galaxy.shared.protocol.DeviceSelfDescription
import com.ufo.galaxy.shared.protocol.DeviceState
import com.wangzan101.mika.settings.KeyCipher
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.CopyOnWriteArrayList

/** 手机这一侧的替身:记下连接让它做的每一件事。 */
class FakePhone : CenterHost {
    val lines = CopyOnWriteArrayList<SpokenLine>()
    val goals = CopyOnWriteArrayList<String>()
    val arrivals = CopyOnWriteArrayList<Pair<String?, String>>()
    val returns = CopyOnWriteArrayList<List<Pair<String, String>>>()
    val questions = CopyOnWriteArrayList<String>()

    override fun describe() = DeviceSelfDescription(
        actions = listOf(DeviceSelfDescription.Action("battery", "Read the battery", DeviceSelfDescription.Effect.READ)),
        declares = DeviceSelfDescription.Declares(answersDecisions = true, showsRequestProgress = true, hostsAgent = "bridge/1"),
        name = "Test phone", kind = "phone",
    )

    override fun state() = DeviceState(battery = 0.5f)
    override suspend fun command(name: String, params: JsonObject): JsonObject =
        if (name == "battery") buildJsonObject { put("level", 50) } else throw IllegalArgumentException("Unknown tool: $name")
    override fun startGoal(taskId: String, goal: String, progress: (JsonObject) -> Unit, done: (JsonObject) -> Unit) {
        goals += goal
        progress(buildJsonObject { put("status", "running") })
        done(buildJsonObject { put("success", true); put("summary", "did: $goal") })
    }
    override fun currentConversation() = "chat"
    override fun linesAfter(conversation: String, afterMs: Long) = lines.filter { it.atMs > afterMs }
    var doing = JsonArray(emptyList())
    override fun running() = doing
    override fun arrived(conversation: String?, text: String) { arrivals += conversation to text }
    override fun returned(conversation: String?, lines: List<Pair<String, String>>) { returns += lines }
    /** 跟着话走的文件:哪几份的单号;不为 null 的 [stuck] 是交不过去。 */
    var stuck: String? = null
    override suspend fun carry(conversation: String, text: String): Carried {
        stuck?.let { throw java.io.IOException(it) }
        val said = com.wangzan101.mika.core.agent.AttachmentLines.parse(text)
        return Carried(said.words, said.files.map { "id-" + it.first.substringAfterLast('/') })
    }
    override fun question(frame: String) { questions += frame }
    /** 连上了几次:每次都该接着发没发完的文件。 */
    @Volatile var connections = 0
    override fun connected() { connections++ }
}

/** 不加密的替身:密钥库只有真机上有。 */
object PlainCipher : KeyCipher {
    override fun encrypt(plain: ByteArray) = plain
    override fun decrypt(data: ByteArray) = data
}
