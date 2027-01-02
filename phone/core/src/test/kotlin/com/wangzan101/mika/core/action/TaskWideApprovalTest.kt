package com.wangzan101.mika.core.action

import com.wangzan101.mika.core.agent.AgentLoop
import com.wangzan101.mika.core.agent.FakeModel
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.cap.image.ImagePort
import com.wangzan101.mika.core.cap.image.SavedImage
import com.wangzan101.mika.core.cap.image.StoredImage
import com.wangzan101.mika.core.cap.phonedata.PhoneDataPort
import com.wangzan101.mika.core.cap.phonedata.PhoneDataWrite
import com.wangzan101.mika.core.model.GeneratedImage
import com.wangzan101.mika.core.model.ImageCapabilities
import com.wangzan101.mika.core.model.ImageReference
import com.wangzan101.mika.core.model.ImageRequest
import com.wangzan101.mika.core.model.ImageResponse
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.safety.gate.ConfirmationGate
import com.wangzan101.mika.core.safety.gate.ConfirmationRequest
import com.wangzan101.mika.core.safety.gate.IrrevAction
import com.wangzan101.mika.core.screen.vision.LocScreen
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「这次任务内同类都允许」:同类(动作、App、对象)第二次不再问,换一类、换对象、新任务照旧问;只有花钱的确认不给这个选项。 */
@OptIn(ExperimentalCoroutinesApi::class)
class TaskWideApprovalTest {
    private class Gallery : ImagePort {
        override val modelName = "test"
        override val capabilities = ImageCapabilities(supportsEdit = false)
        val saved = mutableListOf<String>()
        override suspend fun generate(request: ImageRequest): ImageResponse = error("unused")
        override suspend fun readReference(path: String): ImageReference = error("unused")
        override suspend fun store(image: GeneratedImage, nameHint: String?, prompt: String): StoredImage = error("unused")
        override suspend fun saveToGallery(path: String, name: String?): SavedImage {
            saved += path
            return SavedImage("Pictures/Galaxy/x.png", "content://x", 4)
        }
    }

    private class Phone : PhoneDataPort {
        val sent = mutableListOf<String>()
        val written = mutableListOf<String>()
        override suspend fun read(kind: String, args: JsonObject) = JsonObject(emptyMap())
        override suspend fun write(kind: String, args: JsonObject): JsonObject {
            written += "$kind ${args["id"]}"
            return buildJsonObject { put("ok", JsonPrimitive(true)) }
        }
        override suspend fun sendSms(to: String, text: String, sim: String?): JsonObject {
            sent += "$to:$text"
            return buildJsonObject { put("ok", JsonPrimitive(true)) }
        }
    }

    private var seq = 0
    private fun call(name: String, args: String) = ModelReply(listOf(Part.ToolCall("c${++seq}", name, args)), StopReason.ToolUse, null)
    private fun save(path: String) = call("image_save", """{"path":"$path"}""")
    private fun sms(to: String, text: String) = call("sms_send", """{"to":"$to","text":"$text"}""")
    private fun deleteContact(id: String) = call("phone_data_write", """{"kind":"contact_delete","id":"$id"}""")
    private val done get() = com.wangzan101.mika.core.testing.answerReply("好了")

    private fun loop(m: FakeModel, port: Gallery, gate: ConfirmationGate = ConfirmationGate()) = AgentLoop(
        m, toolDispatcher(LocScreen(), image = port, imageSaveEnabled = true, imageAskBeforeSave = true), "BASE", confirmations = gate,
    )

    private fun loop(m: FakeModel, phone: Phone) = AgentLoop(m, toolDispatcher(LocScreen(), phoneData = phone), "BASE", confirmations = ConfirmationGate())

    /** 跑一次任务,每次停在确认上就按 [answer] 回答;返回每次确认时卡片给不给「同类都允许」。 */
    private suspend fun TestScope.runAnswering(l: AgentLoop, answer: ConfirmChoice): List<Boolean> {
        val asked = mutableListOf<Boolean>()
        val run = async { l.run("存图") }
        while (true) {
            advanceUntilIdle()
            val s = l.state.value as? TaskState.WaitingConfirmation ?: break
            asked += s.taskWide
            l.answerConfirmation(answer)
        }
        run.await()
        return asked
    }

    @Test fun sameKindIsNotAskedAgainAfterAllowingForTheTask() = runTest {
        val port = Gallery()
        val l = loop(FakeModel(save("/workspace/out/images/a.png"), save("/workspace/out/images/b.png"), done), port)
        // 只问了一次,卡片给了「同类都允许」;两张都存了
        assertEquals(listOf(true), runAnswering(l, ConfirmChoice.Task))
        assertEquals(listOf("/workspace/out/images/a.png", "/workspace/out/images/b.png"), port.saved)
    }

    @Test fun allowingOnceStillAsksTheNextTime() = runTest {
        val port = Gallery()
        val l = loop(FakeModel(save("/workspace/out/images/a.png"), save("/workspace/out/images/b.png"), done), port)
        assertEquals(listOf(true, true), runAnswering(l, ConfirmChoice.Once))
        assertEquals(2, port.saved.size)
    }

    @Test fun aNewTaskAsksAgain() = runTest {
        val port = Gallery()
        val gate = ConfirmationGate()
        val first = loop(FakeModel(save("/workspace/out/images/a.png"), done), port, gate)
        assertEquals(listOf(true), runAnswering(first, ConfirmChoice.Task))
        val second = loop(FakeModel(save("/workspace/out/images/b.png"), done), port, gate)
        assertEquals(listOf(true), runAnswering(second, ConfirmChoice.Task))
        assertEquals(2, port.saved.size)
    }

    @Test fun anotherKindIsStillAsked() {
        val gate = ConfirmationGate()
        val gallery = ConfirmationRequest(IrrevAction.other, "", "保存图片到相册:a.png", null, "mika:gallery")
        assertEquals(com.wangzan101.mika.core.safety.gate.DeclareResult.Pending, gate.declare(gallery, gallery.app, taskWide = true))
        gate.decide(ConfirmChoice.Task, 1)
        // 同类:内容(文件名)不同也算
        assertTrue(gate.allowsForTask(gallery.copy(content = "保存图片到相册:b.png")))
        // 换了 App(能力)、换了动作、换了对象都是另一类
        assertFalse(gate.allowsForTask(gallery.copy(app = "mika:movies")))
        assertFalse(gate.allowsForTask(gallery.copy(action = IrrevAction.delete)))
        assertFalse(gate.allowsForTask(gallery.copy(target = "张三")))
        // 给张三发和给李四发不是同一类
        val toZhang = ConfirmationRequest(IrrevAction.send, "张三", "明天见", null, "mika:x")
        gate.declare(toZhang, toZhang.app, taskWide = true)
        gate.decide(ConfirmChoice.Task, 2)
        assertTrue(gate.allowsForTask(toZhang.copy(content = "改到后天")))
        assertFalse(gate.allowsForTask(toZhang.copy(target = "李四")))
    }

    // 发短信、删一条不再问,照做
    @Test fun smsAndSingleDeletesAreDoneWithoutAsking() = runTest {
        val phone = Phone()
        val l = loop(FakeModel(sms("10086", "查话费"), deleteContact("A"), done), phone)
        assertEquals(emptyList<Boolean>(), runAnswering(l, ConfirmChoice.Deny))
        assertEquals(listOf("10086:查话费"), phone.sent)
        assertEquals(1, phone.written.size)
    }

    @Test fun onlySpendingMoneyDoesNotOfferIt() {
        val ask = ConfirmationRequest(IrrevAction.other, "", "x", null, "mika:x")
        assertTrue(Risk(ActionRisk.Change, ask = ask).taskWide)
        assertTrue(Risk(ActionRisk.External, ask = ask).taskWide)
        assertTrue(Risk(ActionRisk.Irreversible, ask = ask).taskWide)
        assertTrue(Risk(ActionRisk.Unknown, ask = ask).taskWide)
        assertTrue(PhoneDataWrite.approvalRisk(buildJsonObject { put("kind", JsonPrimitive("app")); put("op", JsonPrimitive("clear_data")) }).taskWide)
        // 花钱的不给;屏上申报的(只在付款时问)也不给,见 PaymentOnlyAskTest
        assertFalse(Risk(ActionRisk.Change, payment = true, ask = ask).taskWide)
        assertFalse(Risk(ActionRisk.Irreversible, payment = true).taskWide)

        // 卡片没给这个选项时,选了也只算这一次
        val gate = ConfirmationGate()
        gate.declare(ask, ask.app, taskWide = false)
        gate.decide(ConfirmChoice.Task, 1)
        assertFalse(gate.allowsForTask(ask))
    }
}
