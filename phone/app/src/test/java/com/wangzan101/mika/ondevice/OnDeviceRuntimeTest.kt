package com.wangzan101.mika.ondevice

import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.model.Author
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress

/** 推理进程:要用才拉起、大家共用一个、闲下来停、死了再拉、起不来照实说。 */
class OnDeviceRuntimeTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = mutableListOf<FakeProcess>()
    @After fun tearDown() { started.forEach { it.destroy() }; scope.cancel() }

    /** 在命令给的端口上答话的“进程”;头一次问健康时还没装好模型。 */
    private class FakeProcess(val command: List<String>, val env: Map<String, String>, private val dead: Boolean = false) : Process() {
        @Volatile var stopped = dead
        private var polls = 0
        private val server = MockWebServer().apply {
            if (dead) return@apply
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = when {
                    request.path == "/health" -> MockResponse().setResponseCode(if (polls++ == 0) 503 else 200)
                    request.getHeader("Authorization") != "Bearer ${env["LLAMA_API_KEY"]}" -> MockResponse().setResponseCode(401)
                    else -> MockResponse().setBody("""{"choices":[{"message":{"content":"{\"kind\":\"reply\",\"text\":\"在\",\"goal\":\"\"}"}}]}""")
                }
            }
            start(InetAddress.getLoopbackAddress(), command[command.indexOf("--port") + 1].toInt())
        }
        override fun isAlive() = !stopped
        override fun destroy() { if (!stopped) { stopped = true; server.shutdown() } }
        override fun getOutputStream() = java.io.ByteArrayOutputStream()
        override fun getInputStream() = "".byteInputStream()
        override fun getErrorStream() = "".byteInputStream()
        override fun waitFor() = 0
        override fun exitValue() = if (stopped) 0 else throw IllegalThreadStateException()
    }

    private fun runtime(idleStopMs: Long = 60_000, installed: Boolean = true, dead: Boolean = false) = OnDeviceRuntime(
        File("/x/libllama-server.so"), File("/m/language.gguf"), File("/m/vision.gguf"), MutableStateFlow(installed), scope, idleStopMs,
    ) { command, env -> FakeProcess(command, env, dead).also { started += it } }

    private suspend fun ChatModel.say(): String = complete(
        "", listOf(Message(Role.User, listOf(Part.Text("在吗")), Author.User)), listOf(ToolSpec(DeskTools.DISPATCH, "", "{}")),
    ).parts.filterIsInstance<Part.Text>().joinToString { it.text }

    @Test fun startsOnDemandAndIsShared() = runBlocking {
        val r = runtime()
        val model = r.model()!!
        assertTrue("没人用就不启动", started.isEmpty())
        assertEquals(listOf("在", "在", "在"), List(3) { async(Dispatchers.IO) { model.say() } }.awaitAll())
        assertEquals(1, started.size)
        val c = started.single().command
        assertEquals("127.0.0.1", c[c.indexOf("--host") + 1])
        assertFalse("口令不能出现在命令行里,别的程序看得到", c.any { it == started.single().env["LLAMA_API_KEY"] })
    }

    @Test fun stopsWhenIdleAndComesBack() = runBlocking {
        val model = runtime(idleStopMs = 200).model()!!
        model.say()
        withTimeout(5_000) { while (started.single().isAlive) delay(20) }
        assertEquals("在", model.say())
        assertEquals(2, started.size)
        assertFalse("每次换口令", started[0].env == started[1].env)
    }

    @Test fun comesBackAfterTheSystemKilledIt() = runBlocking {
        val model = runtime().model()!!
        model.say()
        started.single().destroy()
        assertEquals("在", model.say())
    }

    @Test fun saysSoWhenItCannotStart() = runBlocking {
        val e = runCatching { runtime(dead = true).model()!!.say() }.exceptionOrNull()
        assertTrue("$e", e is ModelError.ModelNotAvailable)
        assertNull(runtime(installed = false).model())
    }

    @Test fun picksTheBuildThisProcessorCanRun() {
        val new = LlamaBinary.features("processor : 0\nFeatures : fp asimd atomics asimdhp asimddp i8mm\nprocessor : 1\nFeatures : fp asimd atomics asimdhp asimddp i8mm\n")
        assertEquals("libllama-server-i8mm.so", LlamaBinary.pick(new))
        val mixed = LlamaBinary.features("Features : fp atomics asimdhp asimddp i8mm\nFeatures : fp atomics asimdhp asimddp\n")
        assertEquals("有一个核不认得就不能用", "libllama-server.so", LlamaBinary.pick(mixed))
        assertNull(LlamaBinary.pick(setOf("fp", "asimd")))
        assertEquals("libllama-server.so", LlamaBinary.pick(emptySet()))
    }
}
