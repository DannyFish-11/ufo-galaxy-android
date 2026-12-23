package com.wangzan101.mika.settings

import com.wangzan101.mika.core.cap.mcp.McpOAuthTokens
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class McpReadPersistenceTest {
    @get:Rule val tmp = TemporaryFolder()
    private var failNext = false
    private val cipher = object : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain.reversedArray()
        override fun decrypt(data: ByteArray): ByteArray {
            if (failNext) {
                failNext = false
                throw IOException("temporary read error")
            }
            return data.reversedArray()
        }
    }
    private fun store() = McpServerStore(tmp.root, cipher, OkHttpClient())
    private val oauth = McpOAuthTokens("test", clientId = "client", tokenEndpoint = "https://example.com/token")

    @Test fun unreadableCredentialsCannotBeReplacedByOneServer() {
        val s = store()
        val a = s.add("A", "https://a.example/mcp", "one").getOrThrow()
        val b = s.add("B", "https://b.example/mcp").getOrThrow()
        s.setSecret(a.id, "field", "value")
        s.setOAuthTokens(a.id, oauth)
        val file = File(tmp.root, "mcp-server-secrets.bin")
        val original = file.readBytes()
        val changes = listOf<() -> Unit>(
            { s.setToken(b.id, "two") },
            { s.setSecret(b.id, "field", "other") },
            { s.setOAuthTokens(b.id, oauth) },
            { s.clearToken(a.id) },
            { s.remove(a.id) },
        )
        for (change in changes) {
            failNext = true
            assertTrue(runCatching(change).isFailure)
            assertTrue(file.readBytes().contentEquals(original))
            assertEquals(listOf(a, b), store().servers.value)
            assertEquals(setOf(a.id), s.savedTokenIds.value)
        }
        s.setToken(b.id, "two")
        val reopened = store()
        assertEquals("one", reopened.token(a.id))
        assertEquals("two", reopened.token(b.id))
        assertEquals("value", reopened.secret(a.id, "field"))
        assertEquals(oauth, reopened.oauthTokens(a.id))
    }

    @Test fun startupReadFailureCanRecoverWithoutRecreatingTheStore() {
        val id = store().add("A", "https://a.example/mcp", "one").getOrThrow().id
        failNext = true
        val reopened = store()
        assertEquals("one", reopened.token(id))
        assertTrue(reopened.hasToken(id))
    }

    @Test fun invalidFileDoesNotPreventStartupOrGetOverwritten() {
        val file = File(tmp.root, "mcp-server-secrets.bin")
        for (text in listOf("broken", """{"a":null}""", """{"a":123}""")) {
            val bytes = cipher.encrypt(text.toByteArray())
            file.writeBytes(bytes)
            val s = store()
            assertTrue(runCatching { s.setToken("b", "two") }.isFailure)
            assertTrue(file.readBytes().contentEquals(bytes))
            assertFalse(s.hasToken("b"))
        }
    }
}
