package com.ufo.galaxy.model

import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 应用启动和连接服务启动都会来要模型文件:只下一遍,下完记下摘要。 */
class ModelFetchTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val opened = ConcurrentLinkedQueue<String>()

    private val factory = ModelDownloader.HttpFactory { url ->
        opened += url
        object : HttpURLConnection(URL(url)) {
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun getResponseCode() = 200
            override fun getContentLengthLong() = 5L
            override fun getInputStream() = ByteArrayInputStream("bytes".toByteArray()).also { Thread.sleep(50) }
        }
    }

    @Test
    fun `two callers at once download each file once and the digest is kept`() = runBlocking {
        val dir = tmp.newFolder()
        val assets = ModelAssetManager(dir)
        val fetch = ModelFetch(assets, ModelDownloader(dir, httpFactory = factory))
        val got = List(2) { async(Dispatchers.Default) { fetch.ensure() } }.awaitAll()
        assertEquals(listOf(true, true), got)
        assertEquals(2, opened.size)
        assertEquals(2, opened.toSet().size)
        assertNotNull(assets.effectiveChecksum(ModelAssetManager.MODEL_ID_VLM))
        assertTrue(ModelAssetManager(dir).verifyAll().values.all { it == ModelAssetManager.ModelStatus.READY })
    }

    @Test
    fun `without a network it reports incomplete instead of throwing`() = runBlocking {
        val dir = tmp.newFolder()
        assertEquals(false, ModelFetch(ModelAssetManager(dir), noNetworkModelDownloader(dir)).ensure())
    }
}
