package com.wangzan101.mika.voice.cascade

import android.content.ContextWrapper
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.frontdesk.LlmBrain
import com.wangzan101.mika.core.frontdesk.ReplyContext
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.voice.model.MemoryVoiceCatalogBackend
import com.wangzan101.mika.voice.model.VoiceCatalogStore
import com.wangzan101.mika.voice.model.voiceTestEnvironment
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

/** 标准通话的前台:「嘴上答应了却没开工」的检查问哪个模型(#1345 之后聊天页用轻量模型,通话这里以前没传,用的是思考模型)。 */
class CascadeEngineJudgeTest {
    private val engine = CascadeEngine(
        ContextWrapper(null),
        voiceTestEnvironment(VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)),
    )
    private val deskTools = listOf(ToolSpec(DeskTools.DISPATCH, "start work", "{}"))
    private val promise = listOf(Part.Text("好的，我这就去打开它处理。"))
    private val dispatch = listOf(Part.ToolCall("c1", DeskTools.DISPATCH, """{"words":"打开它","title":"处理"}"""))

    // 应用内通话里思考模型只承诺、没派单:判词向轻量模型要;思考模型被问的三轮(承诺、退回后派出、派出后收尾)都不是来要判词的
    @Test fun promiseWithoutStartingIsJudgedByTheLightModel() = runBlocking {
        val think = Scripted(promise, dispatch, listOf(Part.Text("")))
        val light = Judge("STARTED_NOTHING")
        engine.standardBrain(think, "rules", deskTools, background = null, judge = light, recordRequest = true)
            .reply("打开它把上面的事做了", ToolRecorder())
        assertEquals(1, light.asked)
        assertEquals(3, think.seen.size)
        assertEquals(LlmBrain.NOT_STARTED_NOTE, think.seen[1].last().parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
    }

    // 没配轻量模型:思考模型自己判,和改动前一样(承诺、判词、派出、收尾四轮)
    @Test fun withoutALightModelTheThinkModelJudgesItself() = runBlocking {
        val think = Scripted(promise, listOf(Part.Text("STARTED_NOTHING")), dispatch, listOf(Part.Text("")))
        val ctx = ToolRecorder()
        engine.standardBrain(think, "rules", deskTools, background = null, judge = null, recordRequest = true)
            .reply("打开它把上面的事做了", ctx)
        assertEquals(4, think.seen.size)
        assertEquals(LlmBrain.NOT_STARTED_NOTE, think.seen[2].last().parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
        assertEquals(listOf(DeskTools.DISPATCH), ctx.calls)
    }

    /** 按顺序给出几轮回复的假模型(非流式);用完后一直重复最后一轮。 */
    private class Scripted(vararg val replies: List<Part>) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8000, reasoning = false)
        val seen = mutableListOf<List<Message>>()
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            seen += messages
            return ModelReply(replies[minOf(seen.size - 1, replies.size - 1)], StopReason.EndTurn, null)
        }
    }

    /** 判断「答应了却没开工」的假模型:记下被问了几次,回固定的判词。 */
    private class Judge(val verdict: String) : ChatModel {
        override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8000, reasoning = false)
        var asked = 0
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            asked++
            return ModelReply(listOf(Part.Text(verdict)), StopReason.EndTurn, null)
        }
    }

    private class ToolRecorder : ReplyContext {
        val calls = mutableListOf<String>()
        override suspend fun say(delta: String) {}
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            calls += name
            return buildJsonObject { put("status", "started"); put("task_id", "t1") }
        }
    }
}
