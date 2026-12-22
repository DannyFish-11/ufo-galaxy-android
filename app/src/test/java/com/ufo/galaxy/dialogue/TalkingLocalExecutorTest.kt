package com.ufo.galaxy.dialogue

import com.ufo.galaxy.dialogue.LocalDialogueModel.Decision
import com.ufo.galaxy.local.LocalLoopExecutor
import com.ufo.galaxy.local.LocalLoopOptions
import com.ufo.galaxy.local.LocalLoopResult
import com.ufo.galaxy.loop.LoopController
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 手机自己接人的一句话:聊天直接回,要动手交给循环,都记进同一份上下文。 */
class TalkingLocalExecutorTest {

    private val dialogue = PhoneDialogue()
    private val done = mutableListOf<LocalLoopOptions>()
    private val seen = mutableListOf<List<String>>()

    private fun executor(decision: Decision?, loop: LocalLoopResult = result("success", LoopController.STOP_TASK_COMPLETE, answer = "闹钟定好了")) =
        TalkingLocalExecutor(
            dialogue,
            object : LocalDialogueModel {
                override fun decide(history: List<PhoneDialogue.Turn>, said: String): Decision? {
                    seen += history.map { it.text }
                    return decision
                }
            },
            object : LocalLoopExecutor {
                override suspend fun execute(options: LocalLoopOptions): LocalLoopResult { done += options; return loop }
            }
        )

    private fun result(status: String, stop: String?, error: String? = null, answer: String? = null) =
        LocalLoopResult("s", "i", status, 2, stop, error, answer = answer)

    @Test
    fun `chatting is answered without touching the screen`() = runBlocking {
        val r = executor(Decision.Reply("今天星期二")).execute(LocalLoopOptions("今天星期几"))
        assertEquals("今天星期二", r.spoken())
        assertTrue(r.isSuccess)
        assertTrue(done.isEmpty())
        assertEquals(listOf("今天星期几", "今天星期二"), dialogue.recent().map { it.text })
        assertEquals("手机自己答的,中心还不知道", 2, dialogue.unshared().size)
    }

    @Test
    fun `what was said on the computer is understood here and the goal reaches the loop complete`() = runBlocking {
        dialogue.takeBack(listOf("user" to "明早七点有会", "assistant" to "记住了"), 0)
        val r = executor(Decision.Act("定一个明早六点半的闹钟")).execute(LocalLoopOptions("那提前半小时叫我", maxSteps = 5))
        assertEquals(listOf("明早七点有会", "记住了"), seen.single())
        assertEquals("定一个明早六点半的闹钟", done.single().instruction)
        assertEquals("其他要求原样带过去", 5, done.single().maxSteps)
        assertEquals("闹钟定好了", r.spoken())
        assertEquals("那提前半小时叫我", dialogue.recent()[2].text)
    }

    @Test
    fun `without a model a failure says the model is what is missing`() = runBlocking {
        val r = executor(null, result("failed", LoopController.STOP_PLAN_FAILED, "找不到「叫车」")).execute(LocalLoopOptions("叫车"))
        assertEquals("叫车", done.single().instruction)
        assertTrue(r.spoken().contains("本地模型还没就绪"))
        assertTrue(r.spoken().contains("找不到「叫车」"))
    }

    @Test
    fun `steps that ran without anyone checking are not called done`() {
        val unchecked = result("success", LoopController.STOP_PLAN_EXHAUSTED)
        assertFalse(unchecked.isConfirmed)
        assertTrue(unchecked.spoken().contains("没有核对过"))
        assertTrue(result("success", LoopController.STOP_TASK_COMPLETE).isConfirmed)
        assertEquals("没装滴滴", result("failed", LoopController.STOP_GAVE_UP, "没装滴滴").spoken())
    }
}
