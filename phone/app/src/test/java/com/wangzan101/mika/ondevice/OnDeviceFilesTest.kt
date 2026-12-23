package com.wangzan101.mika.ondevice

import com.wangzan101.mika.about.DownloadPhase
import com.wangzan101.mika.download.VerifiedDownload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest

/** 模型文件:向来源问摘要、下、核对、装好、删。来源的行为照 HuggingFace:HEAD 转到存储主机,摘要在转之前那次回应里。 */
class OnDeviceFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val servers = mutableListOf<MockWebServer>()
    private val http = OkHttpClient()
    private var released = 0

    @After fun tearDown() { scope.cancel(); servers.forEach { it.shutdown() } }

    private fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    /** 一个来源;[served] 是真发出来的内容,摘要按 [text] 报。 */
    private fun source(up: Boolean = true, served: (String) -> String = { it }): String = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val name = request.path!!.substringAfterLast('/')
                val text = "weights of $name"
                return when {
                    !up -> MockResponse().setResponseCode(503)
                    request.method == "HEAD" -> MockResponse().setResponseCode(302).setHeader("Location", "https://storage.invalid/x")
                        .setHeader("X-Linked-ETag", "\"${sha(text)}\"").setHeader("X-Linked-Size", "${text.length}")
                    else -> MockResponse().setBody(served(text))
                }
            }
        }
        start()
        servers += this
    }.url("/m/").toString()

    private fun files(vararg sources: String, supported: Boolean = true, metered: Boolean = false, free: Long = Long.MAX_VALUE) =
        OnDeviceFiles(tmp.root.resolve("models"), http, VerifiedDownload(http, scope), supported, { metered }, scope, { released++ }, sources.toList(), { free })

    private fun OnDeviceFiles.await(want: Boolean) = runBlocking { withTimeout(10_000) { installed.first { it == want } } }

    @Test fun downloadsChecksInstallsAndDeletes() {
        val f = files(source())
        assertFalse(f.installed.value)
        assertEquals(OnDeviceFiles.Start.Started, f.start())
        f.await(true)
        assertEquals("weights of ${OnDeviceFiles.LANGUAGE}", f.language.readText())
        assertTrue("重开 App 还认得", files(source()).installed.value)

        f.delete()
        f.await(false)
        runBlocking { withTimeout(10_000) { while (f.language.exists() || f.vision.exists()) kotlinx.coroutines.delay(10) } }
        assertEquals("先停下正在用它的进程", 1, released)
    }

    @Test fun usesTheNextSourceWhenTheFirstIsDown() {
        val f = files(source(up = false), source())
        f.start()
        f.await(true)
    }

    @Test fun wrongContentIsNeverInstalled() {
        val f = files(source(served = { it + "!" }))
        f.start()
        val end = runBlocking { withTimeout(10_000) { f.progress.first { it.phase == DownloadPhase.Failed } } }
        assertEquals(DownloadPhase.Failed, end.phase)
        assertFalse(f.installed.value)
        assertFalse(f.language.exists() && f.vision.exists())
    }

    @Test fun aFileWithoutItsChecksumDoesNotCount() {
        val f = files(source())
        f.language.parentFile!!.mkdirs()
        f.language.writeText("half"); f.vision.writeText("half")
        assertFalse(files(source()).installed.value)
        f.start()
        f.await(true)
        assertEquals("weights of ${OnDeviceFiles.VISION}", f.vision.readText())
    }

    @Test fun asksBeforeUsingMobileDataAndRefusesWithoutSpace() {
        val f = files(source(), metered = true)
        assertEquals(OnDeviceFiles.Start.Metered, f.start())
        assertEquals(0, servers.sumOf { it.requestCount })
        assertEquals(OnDeviceFiles.Start.Started, f.start(confirmed = true))
        f.await(true)
        assertEquals(OnDeviceFiles.Start.NoSpace, files(source(), free = 1_000).also { f.delete(); f.await(false) }.start())
    }

    @Test fun unsupportedPhonesNeverReportInstalled() {
        val f = files(source())
        f.start()
        f.await(true)
        assertFalse(files(source(), supported = false).installed.value)
    }
}
