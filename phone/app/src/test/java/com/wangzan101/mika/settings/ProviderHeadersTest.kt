package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.ModelListResult
import com.wangzan101.mika.core.model.ProviderHeaderPolicy
import com.wangzan101.mika.core.model.headerOrReject
import com.wangzan101.mika.core.model.withHeaders
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import javax.crypto.KeyGenerator

class ProviderHeadersTest {
    @get:Rule val tmp = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = AesGcmKeyCipher { key }
    private val store by lazy { ProviderStore(tmp.root, cipher) }

    @Test fun rejectsInvalidNamesDuplicatesAndEmptyOrUnsafeValues() {
        for (name in listOf("", "Bad Header", "x:y", "Host", "content-Length", "Transfer-Encoding", "ACCEPT-Encoding")) {
            assertFalse(ProviderHeaderPolicy.isNameLegal(name))
        }
        for (value in listOf("", "  ", "line\r\nbreak", "non-ASCII 中")) {
            assertFalse(ProviderHttpHeaders.validate(listOf(ProviderHttpHeader("X-Test", value))))
        }
        val rows = listOf(ProviderHttpHeader("x-test", "a"), ProviderHttpHeader(" X-Test ", "b"))
        assertFalse(ProviderHttpHeaders.validate(ProviderHttpHeaders.normalize(rows)))
        // A header can be set before the builder has a URL.
        Request.Builder().headerOrReject("X-Test", "safe")
    }

    @Test fun requestUsesOnlyEnabledHeadersWithCaseInsensitiveOverridesAndOneKeyPerAttempt() {
        val p = store.connect("Gateway", ProviderConfig.Kind.OpenAiCompat, "https://gateway.test/v1",
            "key1,key2", emptyList(), sessionHeader = "X-Session")
        store.setProviderHeaders(p.id, listOf(
            ProviderHttpHeader(" user-agent ", "custom-agent"), ProviderHttpHeader("x-session", "custom-session"),
            ProviderHttpHeader("authorization", "Custom {{apiKey}}"), ProviderHttpHeader("X-Off", "hidden", false),
        ))
        val headers = store.clientHeaders(p)
        assertEquals(3, headers.size)
        val request = Request.Builder().url(p.baseUrl).build()
        for (key in listOf("key1", "key2")) {
            val sent = request.withHeaders(headers, key)
            assertEquals(listOf("Custom $key"), sent.headers("Authorization"))
            assertEquals(listOf("custom-agent"), sent.headers("User-Agent"))
            assertEquals("custom-session", sent.header("X-Session"))
            assertNull(sent.header("X-Off"))
        }
        assertNull(request.withHeaders(headers, null).header("Authorization"))
        val foreign = request.newBuilder().url("https://other.test/").build().withHeaders(headers, "key")
        assertEquals("Galaxy", foreign.header("User-Agent"))
        assertFalse(headers.toString().contains("custom-session"))
    }

    @Test fun failedWriteKeepsPreviousEncryptedHeadersAndRemovalSurvivesRestart() {
        val p = store.connect("Gateway", ProviderConfig.Kind.OpenAiCompat, "https://gateway.test/v1", null, emptyList())
        val header = ProviderHttpHeader("X-Secret", "do-not-publish")
        store.setProviderHeaders(p.id, listOf(header))
        assertFalse(header.toString().contains(header.value))
        assertFalse(store.configFile.readText().contains(header.value))
        assertFalse(store.headerFile.readText().contains(header.value))
        assertThrows(IOException::class.java) {
            store.headerSecrets.remove(p.id) { throw IOException() }
        }
        assertEquals(listOf(header), store.providerHeaders(p.id))
        assertEquals(listOf(header), ProviderStore(tmp.root, cipher).providerHeaders(p.id))
        store.removeProvider(p.id)
        assertTrue(ProviderStore(tmp.root, cipher).providerHeaders(p.id).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { store.setProviderHeaders(p.id, listOf(header)) }
    }

    @Test fun redactionPreservesShortGatewayFlagsInErrorJson() {
        MockWebServer().use { server ->
            val p = store.connect("Gateway", ProviderConfig.Kind.OpenAiCompat, server.url("/v1").toString(), null, emptyList())
            store.setProviderHeaders(p.id, listOf(
                ProviderHttpHeader("cf-aig-skip-cache", "true"), ProviderHttpHeader("X-Private", "sensitive-value"),
            ))
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"retryable":true,"message":"sensitive-value"}}"""))
            val request = Request.Builder().url(p.baseUrl).build().withHeaders(store.clientHeaders(p), null)
            ProviderStore.modelHttp.newCall(request).execute().use {
                assertEquals("""{"error":{"retryable":true,"message":"[redacted]"}}""", it.body?.string())
            }
        }
    }

    @Test fun listingRedactsAnEchoedCustomValue() = runBlocking {
        MockWebServer().use { server ->
            val p = store.connect("Gateway", ProviderConfig.Kind.OpenAiCompat, server.url("/v1").toString(), "key", emptyList())
            store.setProviderHeaders(p.id, listOf(ProviderHttpHeader("X-Private", "sensitive-value")))
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Rejected sensitive-value"}}"""))
            val result = store.listModels(p) as ModelListResult.Failed
            assertEquals("sensitive-value", server.takeRequest().getHeader("X-Private"))
            assertFalse(result.message.contains("sensitive-value"))
        }
    }
}
