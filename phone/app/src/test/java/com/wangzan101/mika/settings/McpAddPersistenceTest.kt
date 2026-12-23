package com.wangzan101.mika.settings

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class McpAddPersistenceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val cipher = object : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain.reversedArray()
        override fun decrypt(data: ByteArray) = data.reversedArray()
    }
    private fun store() = McpServerStore(tmp.root, cipher, OkHttpClient())
    private val newServer = McpServerConfig(name = "new", url = "https://new.example/mcp")

    @Test fun failedCredentialWriteLeavesNoServerAndRetryAddsJustOne() {
        val s = store()
        val old = s.add("old", "https://old.example/mcp", "one").getOrThrow()
        val blocked = File(tmp.root, "mcp-server-secrets.bin.tmp")
        assertTrue(blocked.mkdir())
        assertTrue(s.add(newServer, "two").isFailure)
        for (view in listOf(s, store())) {
            assertEquals(listOf(old), view.servers.value)
            assertEquals("one", view.token(old.id))
            assertFalse(view.hasToken(newServer.id))
        }
        assertTrue(blocked.delete())
        s.add(newServer, " two ").getOrThrow()
        assertEquals(listOf(old, newServer), store().servers.value)
        assertEquals("two", store().token(newServer.id))
    }

    @Test fun failedConfigWriteRollsBackOnlyTheNewCredential() {
        val s = store()
        val old = s.add("old", "https://old.example/mcp", "one").getOrThrow()
        assertTrue(File(tmp.root, "mcp-servers.json.tmp").mkdir())
        assertTrue(s.add(newServer, "two").isFailure)
        for (view in listOf(s, store())) {
            assertEquals(listOf(old), view.servers.value)
            assertEquals(setOf(old.id), view.savedTokenIds.value)
            assertEquals("one", view.token(old.id))
        }
    }

    @Test fun duplicateIdCannotOverwriteExistingCredential() {
        val s = store()
        s.add(newServer, "one").getOrThrow()
        assertTrue(s.add(newServer, "two").isFailure)
        assertEquals("one", store().token(newServer.id))
    }

    @Test fun noTokenDoesNotRequireWritableSecrets() {
        assertTrue(File(tmp.root, "mcp-server-secrets.bin.tmp").mkdir())
        store().add(newServer, "  ").getOrThrow()
        assertEquals(listOf(newServer), store().servers.value)
    }
}
