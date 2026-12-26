package com.wangzan101.mika.crossdevice

import com.ufo.galaxy.shared.protocol.DeviceSelfDescription.Action
import com.ufo.galaxy.shared.protocol.DeviceSelfDescription.Effect
import com.ufo.galaxy.shared.protocol.DeviceSelfDescription.Params
import com.wangzan101.mika.core.cap.channel.ChannelOwnerPort
import com.wangzan101.mika.core.cap.channel.ChannelOwnerResult.Status
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * 电脑借手机绑好的消息渠道(微信、Telegram、Discord、Slack)给用户本人发消息:渠道、登录、去重都是手机现成的那一套,
 * 电脑不另接一遍。只到得了用户自己的聊天;要发给别人,是把整件事交给手机去做。
 */
class OwnerChat(private val port: () -> ChannelOwnerPort) {
    /** 没绑渠道时不报这个动作。绑定变了,下一次报能力就跟着变。 */
    fun action(): Action? = port().channels().takeIf { it.isNotEmpty() }?.let { bound ->
        Action(NAME, "Send a message to the user's own chat in a messenger bound to this phone; the default is ${bound.first()}. " +
            "It reaches only the user. To message somebody else, hand the phone the whole goal.", Effect.NOTIFY,
            Params.obj("text" to Params.string("What to tell the user", MAX_TEXT),
                "channel" to Params.oneOf(bound, "Only when the user named one"), required = listOf("text")))
    }

    suspend fun send(params: JsonObject): JsonObject {
        val text = params.text("text")
        require(text.isNotBlank() && text.length <= MAX_TEXT) { "text is required, at most $MAX_TEXT characters" }
        val sent = port().send(text, params.text("channel").ifBlank { null })
        // 没确认送到也不算失败:说成失败,电脑那边就会再发一遍
        check(sent.status == Status.Delivered || sent.status == Status.Uncertain) { sent.message ?: "not sent" }
        return buildJsonObject {
            put("status", sent.status.name.lowercase())
            sent.message?.let { put("note", it) }
        }
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    companion object {
        const val NAME = "message_me"
        private const val MAX_TEXT = 4_000
    }
}
