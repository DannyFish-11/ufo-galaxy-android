package com.wangzan101.mika.crossdevice

import com.ufo.galaxy.bridge.BridgeAgentRuntime
import com.ufo.galaxy.shared.protocol.DeviceSelfDescription
import com.ufo.galaxy.shared.protocol.DeviceState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.util.UUID

/** 电脑不认这台手机了(令牌作废、换了身份):再连多少次都一样,要重新配对。 */
class CenterRefused(message: String) : Exception(message)

/**
 * 手机和电脑之间的 AIP v3 帧。手机这边要会说的就这几种:登记、报能力、心跳、动作结果;
 * 对话、交接、整件事走 A2A,由共享的 [BridgeAgentRuntime] 拼。
 */
class CenterFrames(private val deviceId: () -> String, private val model: String, private val osVersion: String,
                   private val now: () -> Long = System::currentTimeMillis) {

    private fun frame(type: String, more: Map<String, JsonElement>): String = JsonObject(mapOf(
        "type" to JsonPrimitive(type),
        "version" to JsonPrimitive("3.0"),
        "device_id" to JsonPrimitive(deviceId()),
        "timestamp" to JsonPrimitive(now()),
        "message_id" to JsonPrimitive(UUID.randomUUID().toString()),
    ) + more).toString()

    private fun identity(self: DeviceSelfDescription): Map<String, JsonElement> = mapOf(
        "device_type" to JsonPrimitive(TYPE),
        "platform" to JsonPrimitive(TYPE),
        "supported_actions" to JsonArray(self.actions.map { JsonPrimitive(it.name) }),
    )

    fun register(token: String, self: DeviceSelfDescription): String = frame("device_register", identity(self) + mapOf(
        "name" to JsonPrimitive(model),
        "model" to JsonPrimitive(model),
        "os_version" to JsonPrimitive(osVersion),
        "token" to JsonPrimitive(token),
    ))

    fun capabilities(self: DeviceSelfDescription): String = frame("capability_report", identity(self) + mapOf(
        "bridge_agent" to JsonPrimitive(BridgeAgentRuntime.BRIDGE_VERSION),
        DeviceSelfDescription.KEY to self.toJson(),
    ))

    fun heartbeat(state: DeviceState): String = frame("heartbeat", mapOf("payload" to buildJsonObject { put(DeviceState.KEY, state.toJson()) }))

    fun commandResult(commandId: String, result: JsonObject): String = frame("command_result", mapOf(
        "command_id" to JsonPrimitive(commandId),
        "correlation_id" to JsonPrimitive(commandId),
        "success" to (result["success"] ?: JsonPrimitive(false)),
        "payload" to result,
    ))

    companion object {
        const val TYPE = "android"

        /** 登记的回执:被拒时是 [CenterRefused](要重新配对)或普通异常(过会儿再试),登记上了是 null。 */
        fun refusal(ack: JsonObject): Exception? {
            if ((ack["success"] as? JsonPrimitive)?.booleanOrNull != false) return null
            val code = ack.str("error_code")
            val why = ack.str("message").ifBlank { code }.ifBlank { "registration refused" }
            return if (code in NEEDS_PAIRING) CenterRefused(why) else java.io.IOException(why)
        }

        private val NEEDS_PAIRING = setOf("INGRESS_AUTHENTICATION_FAILED", "INGRESS_IDENTITY_MISMATCH")
    }
}

internal fun JsonObject.str(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
