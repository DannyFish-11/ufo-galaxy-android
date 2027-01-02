package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.agent.ContextBuilder
import com.wangzan101.mika.core.agent.ContextKind
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.model.TokenEstimate
import com.wangzan101.mika.core.model.StreamingChatModel
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.model.Usage
import com.wangzan101.mika.core.model.usage.ConversationMeter
import com.wangzan101.mika.core.model.usage.ConversationUsage
import com.wangzan101.mika.core.model.usage.UsagePurpose
import com.wangzan101.mika.core.model.usage.UsageSink
import com.wangzan101.mika.core.model.usage.UsageSource
import com.wangzan101.mika.core.model.usage.metered
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskBrainTest {
    /** 假的流式模型：记下每次收到的 messages，回一句固定的话。 */
    private class FakeModel(val answer: String = "好的", contextTokens: Int = 8000) : StreamingChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = contextTokens, reasoning = false)
        val seen = mutableListOf<List<Message>>()
        val systems = mutableListOf<String>()
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("unused")
        override suspend fun completeStreaming(
            system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
        ): ModelReply {
            seen += messages
            systems += system
            onText(answer)
            return ModelReply(listOf(Part.Text(answer)), StopReason.EndTurn, null)
        }
    }

    private class Recorder : ReplyContext {
        val said = StringBuilder()
        override suspend fun say(delta: String) { said.append(delta) }
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? = null
    }

    private fun Message.text() = parts.filterIsInstance<Part.Text>().joinToString("") { it.text }

    @Test
    fun noticeIsAddedAsMikaNoteAndAnswered() = runBlocking {
        val model = FakeModel("订好了，七点。")
        val ctx = Recorder()
        LlmBrain(model, "rules", emptyList()).notice("Task A finished: booked", ctx)
        val last = model.seen.single().last()
        assertEquals(Role.User, last.role)
        assertEquals(Author.Mika, last.author)
        assertTrue(last.text().startsWith("[update] "))
        assertEquals("[update] Task A finished: booked", last.text())
        assertEquals("订好了，七点。", ctx.said.toString())
    }

    @Test
    fun seedPutsPriorTurnsBeforeFirstReply() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(Turn("订日料", "好，我让后面去订", "desk")))
        brain.reply("几点？", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("订日料", "好，我让后面去订", "几点？"), messages.map { it.text() })
        assertEquals(Author.User, messages[0].author)
    }

    @Test
    fun seedMergesSameRoleNeighboursAndDropsALeadingAssistantMessage() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        // 对话开头是后台写回的进展(只有结果、没有用户原话),中间有一轮用户说了话但没有回答
        brain.seed(listOf(
            Turn("", "任务开始了", "desk"),
            Turn("订日料", "", "desk"),
            Turn("七点的", "好，我让后面去订", "desk"),
            Turn("", "订好了", "desk"),
        ))
        brain.reply("几点？", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("订日料\n七点的", "好，我让后面去订\n订好了", "几点？"), messages.map { it.text() })
        assertEquals(Author.User, messages[0].author)
    }

    @Test
    fun seedEndingOnUnansweredUserTurnMergesTheNextUserMessage() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        // 上一轮前台只派了活、没说话(或者失败、被停下):存下来的最后一行只有用户原话
        brain.seed(listOf(Turn("订日料", "好，我让后面去订", "desk"), Turn("再查下天气", "", "desk")))
        brain.reply("几点？", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("订日料", "好，我让后面去订", "再查下天气\n几点？"), messages.map { it.text() })
        assertEquals(Author.User, messages.last().author)
    }

    @Test
    fun noticeAfterUnansweredUserTurnKeepsRolesAlternating() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(Turn("再查下天气", "", "desk")))
        brain.notice("Task A finished: sunny", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User), messages.map { it.role })
        assertEquals("再查下天气\n[update] Task A finished: sunny", messages.single().text())
        // 有用户原话的那条仍算用户说的,截断历史时不会被当成前台的说明丢掉
        assertEquals(Author.User, messages.single().author)
    }

    @Test
    fun seedAfterHistoryIsIgnored() = runBlocking {
        val model = FakeModel("你好")
        val brain = LlmBrain(model, "rules", emptyList())
        brain.reply("在吗", Recorder())
        brain.seed(listOf(Turn("订日料", "好，我让后面去订", "succeeded")))
        brain.reply("几点？", Recorder())
        assertEquals(listOf("在吗", "你好", "几点？"), model.seen.last().map { it.text() })
    }

    // 写回对话的结果原样给,不截:最近的、更早的都是全文
    @Test
    fun seedKeepsEveryResultWhole() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        val older = "旧".repeat(5_000)
        val latest = "新".repeat(20_000) + "第八条"
        brain.seed(listOf(
            Turn("查一下上周的", "", "desk"),
            Turn("", older, "desk_report"),
            Turn("再列一份清单", "好，我去列", "desk"),
            Turn("", latest, "desk_report"),
        ))
        brain.reply("第八条是什么？", Recorder())
        val texts = model.seen.single().map { it.text() }
        assertTrue(texts.any { latest in it })
        assertTrue(texts.any { older in it })
        assertTrue(texts.none { "[truncated" in it })
    }

    /** 一件任务的汇报带上它的编号:追问细节时前台用它整篇读结果和文档。 */
    @Test
    fun seedTagsATaskReportWithItsId() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(
            Turn("查一下上周的", "", "desk", deskTasks = listOf("c1")),
            Turn("", "上周三笔", "desk_report", deskTasks = listOf("c1")),
            Turn("再说一句", "好", "desk"),
        ))
        brain.reply("嗯", Recorder())
        assertTrue(model.seen.single().map { it.text() }.any { it.endsWith("上周三笔\n[task_id c1]") })
    }

    // 聊得久了,历史开头按条数截掉:截掉的话折成一条摘要尾注跟在历史后面,不是直接消失;历史照旧从用户开口的一轮起
    @Test
    fun trimmedTurnsAreFoldedIntoATrailingNote() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed((1..30).map { Turn("第${it}句", "回${it}句", "desk") })
        brain.reply("我们最开始聊的是什么？", Recorder())
        val messages = model.seen.single()
        // 摘要排在完整历史之后、带 uncached 标记:它每轮都在变,不能让历史本身跟着缓存失效
        val summary = messages.last()
        assertEquals(Role.User, summary.role)
        assertEquals(Author.Mika, summary.author)
        assertTrue(summary.text(), summary.uncached)
        assertEquals(ContextKind.PriorTurns, ContextBuilder.kindOf(summary))
        val text = summary.text()
        assertTrue(text, text.contains("The user said: 第1句\nGalaxy replied: 回1句\n"))
        assertTrue(text, text.contains("Galaxy replied: 回11句\n"))
        assertFalse(text, text.contains("第12句"))
        assertFalse(text, text.contains("left out"))
        // 历史本身还是从用户开口的一轮起、到这句问话为止
        assertEquals(listOf("第12句", "回12句"), messages.subList(0, 2).map { it.text() })
        assertEquals("回30句", messages[messages.lastIndex - 2].text())
        assertEquals("我们最开始聊的是什么？", messages[messages.lastIndex - 1].text())
    }

    // 摘要只记用户说的话和 Mika 回的话:工具调用、工具结果都不记
    @Test
    fun foldedSummaryKeepsOnlyWhatWasSaid() = runBlocking {
        val seen = mutableListOf<List<Message>>()
        var called = false
        val model = object : ChatModel {
            override val name = "desk"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                seen += messages
                return if (called) ModelReply(listOf(Part.Text("好了，停了。")), StopReason.EndTurn, null)
                else {
                    called = true
                    ModelReply(listOf(Part.ToolCall("c1", DeskTools.CANCEL, """{"task_id":"t9","words":"停"}""")), StopReason.ToolUse, null)
                }
            }
        }
        val ctx = object : ReplyContext {
            override suspend fun say(delta: String) {}
            override suspend fun callTool(name: String, arguments: JsonObject): JsonObject = buildJsonObject { put("status", "ok") }
        }
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.reply("把那件事停了", ctx)
        brain.reply("谢谢", Recorder())
        // 第一轮的四条(用户的话、带着调用的那条、工具结果、Mika 回的话)都已被截掉,历史里只剩这次的一句;摘要跟在它后面
        val messages = seen.last()
        assertEquals(listOf(Role.User, Role.User), messages.map { it.role })
        assertEquals(listOf(Author.User, Author.Mika), messages.map { it.author })
        val summary = messages.last()
        assertTrue(summary.text(), summary.uncached)
        assertEquals(ContextKind.PriorTurns, ContextBuilder.kindOf(summary))
        assertTrue(summary.text(), ContextBuilder.bodyOf(summary)!!.endsWith("The user said: 把那件事停了\nGalaxy replied: 好了，停了。"))
        // 调用和它的结果不进摘要
        for (hidden in listOf(DeskTools.CANCEL, "t9", "status")) assertFalse(hidden, hidden in summary.text())
    }

    // 聊得很久、摘要放不下:开头几轮固定留着(「我们最开始聊的是什么」答得上),从中间丢,写明中间省略了几轮;
    // 一句话太长只留开头。默认预算和小窗口(按窗口收紧)都一样
    @Test
    fun foldedSummaryKeepsTheOpeningTurnsAndDropsFromTheMiddle() = runBlocking {
        for (window in listOf(0, 8000)) {
            val model = FakeModel(contextTokens = window)
            val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
            val long = "字".repeat(LlmBrain.FOLDED_LINE_MAX_CHARS)
            brain.seed((1..60).map { Turn("第${it}句$long", "回${it}句", "desk") })
            brain.reply("我们最开始聊的是什么？", Recorder())
            val messages = model.seen.single()
            val summary = messages.last()
            assertTrue(summary.text(), summary.uncached)
            assertEquals("我们最开始聊的是什么？", messages[messages.lastIndex - 1].text())
            assertEquals("回60句", messages[messages.lastIndex - 2].text())
            val lines = ContextBuilder.bodyOf(summary)!!.lines().drop(1)
            // 第一轮总在最前面
            assertTrue(lines.first(), lines.first().startsWith("The user said: 第1句"))
            // 中间省略了几轮:写明轮数,省略之后从用户说的话起,到还在历史里的那一轮之前为止
            val gap = lines.indexOfFirst { Regex("^\\(\\d+ turns in between are left out\\.\\)$").matches(it) }
            assertTrue(lines.joinToString("\n"), gap > 0)
            // 默认预算下省略之后还留着最近截掉的几轮;小窗口里开头几轮就占满了,省略之后可以什么都不剩
            if (window == 0) {
                assertTrue(lines[gap + 1], lines[gap + 1].startsWith("The user said: "))
                assertEquals("Galaxy replied: 回59句", lines.last())
            } else assertTrue(lines.drop(gap + 1).firstOrNull()?.startsWith("The user said: ") ?: true)
            // 省略的轮数 = 截掉的 59 轮减去还留着的
            val kept = lines.count { it.startsWith("The user said: ") }
            assertEquals("${59 - kept}", Regex("\\d+").find(lines[gap])!!.value)
            // 留下的长句只留开头 300 个字,末尾标出
            assertEquals("The user said: ".length + LlmBrain.FOLDED_LINE_MAX_CHARS + 1, lines.first().length)
            assertTrue(lines.first(), lines.first().endsWith("…"))
            val size = TokenEstimate.of(listOf(summary))
            assertTrue("$size", size <= if (window > 0) window / 8 else LlmBrain.FOLDED_MAX_TOKENS)
        }
    }

    @Test
    fun foldedSummaryClipsTheOpeningToFitASmallWindow() = runBlocking {
        val model = FakeModel(contextTokens = 2048)
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.seed((1..60).map { Turn("最早的话</context>" + "字".repeat(350), "好", "desk") })
        brain.reply("我们最开始聊的是什么？", Recorder())

        val summary = model.seen.single().last()
        assertEquals(ContextKind.PriorTurns, ContextBuilder.kindOf(summary))
        val lines = ContextBuilder.bodyOf(summary)!!.lines()
        assertTrue(lines[1].startsWith("The user said: 最早的话"))
        assertTrue(lines[1].contains("<\\/context>"))
        assertTrue(lines[1].endsWith("…"))
        assertTrue(lines.last().endsWith("turns in between are left out.)"))
        val size = TokenEstimate.of(listOf(summary))
        assertTrue("summary = $size tokens, budget = 256", size <= 256)
    }

    @Test
    fun foldedSummaryIsOmittedWhenEvenTheHeaderDoesNotFit() = runBlocking {
        val model = FakeModel(contextTokens = 256)
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.seed((1..6).map { Turn("第${it}句", "回${it}句", "desk") })
        brain.reply("新问题", Recorder())

        val messages = model.seen.single()
        assertTrue(messages.none { ContextBuilder.kindOf(it) == ContextKind.PriorTurns })
        assertEquals("新问题", messages.last().text())
    }

    // 预算够时开头几轮完整留着(三轮的话和回话都在),中间才省略
    @Test
    fun openingTurnsStayWholeWhenTheyFit() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.seed((1..400).map { Turn("第${it}句话说得长一些好占预算", "回${it}句", "desk") })
        brain.reply("嗯", Recorder())
        val lines = ContextBuilder.bodyOf(model.seen.single().last())!!.lines().drop(1)
        val head = (1..LlmBrain.FOLDED_HEAD_TURNS).flatMap { listOf("The user said: 第${it}句话说得长一些好占预算", "Galaxy replied: 回${it}句") }
        assertEquals(head, lines.take(head.size))
        assertTrue(lines[head.size], lines[head.size].endsWith("turns in between are left out.)"))
    }

    @Test
    fun backgroundIsTrailingNoteNotSystemNorHistory() = runBlocking {
        val model = FakeModel()
        val asked = mutableListOf<String>()
        var version = 0
        val background = DeskBackground { last -> asked += last; "BOARD v${++version}" }
        val brain = LlmBrain(model, "rules", emptyList(), background = background)
        brain.reply("订日料", Recorder())
        brain.notice("Task A started", Recorder())
        brain.reply("几点？", Recorder())

        // system 每次一字不差,缓存前缀稳定。
        assertEquals(listOf("rules", "rules", "rules"), model.systems)
        assertEquals(listOf("订日料", "订日料", "几点？"), asked)
        model.seen.forEachIndexed { i, messages ->
            val last = messages.last()
            assertEquals(Role.User, last.role)
            assertEquals(Author.Mika, last.author)
            assertTrue(last.uncached)
            assertTrue(last.text().startsWith(LlmBrain.BACKGROUND_PREFIX))
            assertTrue(last.text().endsWith("BOARD v${i + 1}"))
            // 背景只在最后一条,之前的(包括上一次的背景)都不在。
            messages.dropLast(1).forEach { assertFalse(it.text().contains("BOARD")); assertFalse(it.uncached) }
        }
        // 下一次的前缀就是上一次去掉背景后的历史再往后接。
        assertEquals(model.seen[0].dropLast(1), model.seen[1].take(model.seen[0].size - 1))
    }

    @Test
    fun noBackgroundKeepsSystemAsIs() = runBlocking {
        val model = FakeModel()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { null }).reply("在吗", Recorder())
        LlmBrain(model, "rules", emptyList()).reply("在吗", Recorder())
        assertEquals(listOf("rules", "rules"), model.systems)
        assertEquals(listOf(listOf("在吗"), listOf("在吗")), model.seen.map { m -> m.map { it.text() } })
    }

    @Test
    fun backgroundWithoutUserTurnGetsEmptyText() = runBlocking {
        val model = FakeModel()
        val asked = mutableListOf<String>()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { asked += it; null }).notice("Task A started", Recorder())
        assertEquals(listOf(""), asked)
    }

    // 背景画不出来(任务板或记忆源抛错)只少这条附注,这次回话照常说完。
    @Test
    fun throwingBackgroundDoesNotFailReply() = runBlocking {
        val model = FakeModel()
        val said = Recorder()
        val logged = mutableListOf<String>()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { error("board broke") }, log = { logged += it })
            .reply("在吗", said)
        assertEquals("好的", said.said.toString())
        assertTrue(logged.single().contains("board broke"))
        assertEquals(listOf(listOf("在吗")), model.seen.map { m -> m.map { it.text() } })
    }

    @Test
    fun meteredReplyWithBackgroundAndToolCallRecordsTokensAndComposition() = runBlocking {
        var call = 0
        val inner = object : StreamingChatModel {
            override val name = "desk-main"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 32_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("unused")
            override suspend fun completeStreaming(
                system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
            ): ModelReply = when (++call) {
                1 -> ModelReply(
                    listOf(Part.ToolCall("c1", "desk_dispatch", """{"words":"查天气"}""")),
                    StopReason.ToolUse, Usage(100, 15, 60, cacheReported = true),
                )
                else -> {
                    onText("好，在查。")
                    ModelReply(listOf(Part.Text("好，在查。")), StopReason.EndTurn, Usage(150, 20, 120, cacheReported = true))
                }
            }
        }.metered(UsageSource("p1", "Provider", "desk-main", UsagePurpose.Main), UsageSink { _, _ -> })
        val background = DeskBackground {
            "${DeskBackground.TASKS_HEADING}\n- child-1: running\n\n${DeskBackground.MEMORY_HEADING}\nUser likes tea"
        }
        val tool = ToolSpec("desk_dispatch", "Dispatch background work", "{}")
        var totals = ConversationUsage()
        val meter = ConversationMeter { change -> totals = change(totals) }
        val ctx = object : ReplyContext {
            override suspend fun say(delta: String) {}
            override suspend fun callTool(name: String, arguments: JsonObject): JsonObject =
                buildJsonObject { put("status", "started") }
        }

        withContext(meter) {
            LlmBrain(inner, "You are Galaxy", listOf(tool), background = background).reply("帮我查天气", ctx)
        }

        assertEquals(250L, totals.input)
        assertEquals(35L, totals.output)
        assertEquals(180L, totals.cached)
        assertEquals(250L, totals.cacheReportedInput)
        val latest = totals.latest!!
        assertEquals("desk-main", latest.model)
        assertEquals(2, latest.step)
        assertEquals(32_000, latest.window)
        assertTrue(latest.instructions > 0)
        assertTrue(latest.dialogue > 0)
        assertTrue(latest.references > 0)
        assertTrue(latest.runtime > 0)
        assertTrue(latest.toolsAndMedia > 0)
    }

    @Test
    fun noticeLateResultAndRecordRequestFlagClassifyAndRespectSetting() = runBlocking {
        val plain = object : ChatModel {
            override val name = "plain-desk"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 16_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) =
                ModelReply(listOf(Part.Text("收到")), StopReason.EndTurn, Usage(80, 10, 40, cacheReported = true))
        }.metered(UsageSource("p1", "Provider", "plain-desk", UsagePurpose.Main), UsageSink { _, _ -> })
        var totals = ConversationUsage()
        val meter = ConversationMeter { change -> totals = change(totals) }

        withContext(meter) {
            LlmBrain(plain, "rules", emptyList(), recordRequest = false).reply("你好", Recorder())
            assertEquals(80L, totals.input)
            assertEquals(10L, totals.output)
            assertNull(totals.latest)

            LlmBrain(plain, "rules", emptyList()).notice("Task A failed", Recorder())
            val noticeSnap = totals.latest!!
            assertEquals("plain-desk", noticeSnap.model)
            assertEquals(1, noticeSnap.step)
            assertEquals(16_000, noticeSnap.window)
            assertTrue(noticeSnap.runtime > 0)
            assertEquals(0L, noticeSnap.references)
            assertEquals(0L, noticeSnap.toolsAndMedia)

            LlmBrain(plain, "rules", emptyList()).lateResult("desk_dispatch", buildJsonObject { put("status", "ok") }, Recorder())
            assertTrue(totals.latest!!.toolsAndMedia > 0)
        }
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
        val said = StringBuilder()
        val calls = mutableListOf<String>()
        /** 每一步开口前记下第几步(nextRound 之后算新一步)。 */
        val rounds = mutableListOf<String>()
        var round = 0
        override suspend fun nextRound() { round++ }
        override suspend fun say(delta: String) { said.append(delta); rounds += "$round:$delta" }
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            calls += name
            return buildJsonObject { put("status", "started"); put("task_id", "t1") }
        }
    }

    private val deskTools = listOf(ToolSpec(DeskTools.DISPATCH, "start work", "{}"))
    private val promise = listOf(Part.Text("好的，我这就去打开它处理。"))
    private val dispatch = listOf(Part.ToolCall("c1", DeskTools.DISPATCH, """{"words":"打开它","title":"处理"}"""))

    // 看到工具结果后的每一步之前都告诉入口「新一步开始」,入口据此只留最后开口那一步的话
    @Test
    fun everyRoundAfterToolResultsIsMarked() = runBlocking {
        val model = Scripted(listOf(Part.Text("我来接着操作。")) + dispatch, listOf(Part.Text("已经开始了。")))
        val ctx = ToolRecorder()
        LlmBrain(model, "rules", deskTools).reply("看下我的主页", ctx)
        assertEquals(listOf("0:我来接着操作。", "1:已经开始了。"), ctx.rounds)
    }

    // 只说了「这就去做」却没调工具:退回一次,前台随即把活派出去;用户只看到原来那句话
    @Test
    fun promiseWithoutStartingIsSentBackOnceAndThenStarted() = runBlocking {
        val model = Scripted(promise, dispatch, listOf(Part.Text("")))
        val ctx = ToolRecorder()
        LlmBrain(model, "rules", deskTools, judge = Judge("STARTED_NOTHING")).reply("打开它把上面的事做了", ctx)
        assertEquals(listOf(DeskTools.DISPATCH), ctx.calls)
        val note = model.seen[1].last()
        assertEquals(Author.Mika, note.author)
        assertEquals(LlmBrain.NOT_STARTED_NOTE, note.text())
        assertEquals("好的，我这就去打开它处理。", ctx.said.toString())
    }

    // 判词说没问题、这一轮已经调过工具、或是 [update] 通知:都不退回,也不多问判断模型
    @Test
    fun repliesThatNeedNoWorkOrAlreadyStartedItAreLeftAlone() = runBlocking {
        val fine = Judge("FINE")
        val chat = Scripted(listOf(Part.Text("要发什么内容?")))
        LlmBrain(chat, "rules", deskTools, judge = fine).reply("给妈妈发条消息", ToolRecorder())
        assertEquals(1, chat.seen.size)
        assertEquals(1, fine.asked)

        val strict = Judge("STARTED_NOTHING")
        val started = Scripted(dispatch, promise)
        LlmBrain(started, "rules", deskTools, judge = strict).reply("打开它", ToolRecorder())
        assertEquals(2, started.seen.size)
        assertEquals(0, strict.asked)

        val noticed = Scripted(promise)
        LlmBrain(noticed, "rules", deskTools, judge = strict).notice("Task A finished", ToolRecorder())
        assertEquals(1, noticed.seen.size)
        assertEquals(0, strict.asked)
    }

    // 没有派活工具的前台(AI 电话那一套)说了也开不了工,不判断
    @Test
    fun deskThatCannotStartWorkIsNotJudged() = runBlocking {
        val strict = Judge("STARTED_NOTHING")
        val model = Scripted(promise)
        LlmBrain(model, "rules", listOf(ToolSpec("ask_owner", "ask", "{}")), judge = strict).reply("帮我问问机主", ToolRecorder())
        assertEquals(1, model.seen.size)
        assertEquals(0, strict.asked)
    }
}
