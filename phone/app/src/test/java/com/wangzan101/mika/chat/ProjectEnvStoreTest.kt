package com.wangzan101.mika.chat

import com.wangzan101.mika.settings.KeyCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class ProjectEnvStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private object Flip : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        override fun decrypt(data: ByteArray) = encrypt(data)
    }

    @Test fun savesEncryptedAndReadsBackInAFreshStore() {
        val dir = tmp.newFolder()
        val id = UUID.randomUUID().toString()
        ProjectEnvStore(dir, Flip).set(id, mapOf("API_KEY" to "sk-secret", "REGION" to "cn=north")).getOrThrow()
        assertFalse(dir.listFiles()!!.single().readText().contains("sk-secret"))
        assertEquals(mapOf("API_KEY" to "sk-secret", "REGION" to "cn=north"), ProjectEnvStore(dir, Flip).get(id))
    }

    @Test fun builtInNamesAreRefusedAndNothingIsSaved() {
        val store = ProjectEnvStore(tmp.newFolder(), Flip)
        val id = UUID.randomUUID().toString()
        assertTrue(store.set(id, mapOf("OK" to "1", "PATH" to "/x")).isFailure)
        assertTrue(store.set(id, mapOf("https_proxy" to "x")).isFailure)
        assertEquals(emptyMap<String, String>(), store.get(id))
    }

    @Test fun emptyOrDeletedLeavesNoFile() {
        val dir = tmp.newFolder()
        val store = ProjectEnvStore(dir, Flip)
        val id = UUID.randomUUID().toString()
        store.set(id, mapOf("A" to "1")).getOrThrow()
        store.set(id, emptyMap()).getOrThrow()
        assertTrue(dir.listFiles()!!.isEmpty())
        store.set(id, mapOf("A" to "1")).getOrThrow()
        store.delete(id)
        assertTrue(dir.listFiles()!!.isEmpty())
        assertEquals(emptyMap<String, String>(), store.get(id))
    }

    @Test fun failedClearKeepsCachedValuesUntilRetrySucceeds() {
        val dir = tmp.newFolder()
        val store = ProjectEnvStore(dir, Flip)
        val id = UUID.randomUUID().toString()
        val original = mapOf("REGION" to "north")
        store.set(id, original).getOrThrow()
        // 用非空目录稳定复现删除失败,不依赖测试进程的文件权限。
        val target = dir.listFiles()!!.single()
        val saved = tmp.root.resolve("saved")
        assertTrue(target.renameTo(saved))
        assertTrue(target.mkdir())
        val child = target.resolve("block")
        assertTrue(child.createNewFile())
        assertTrue(store.set(id, emptyMap()).isFailure)
        assertEquals(original, store.get(id))

        assertTrue(child.delete())
        assertTrue(target.delete())
        assertTrue(saved.renameTo(target))
        store.set(id, emptyMap()).getOrThrow()
        assertFalse(target.exists())
        assertTrue(store.get(id).isEmpty())
        assertTrue(ProjectEnvStore(dir, Flip).get(id).isEmpty())
        store.set(id, emptyMap()).getOrThrow()
    }

    @Test fun parseReadsLinesAndPointsAtTheBadOne() {
        val vars = ProjectEnvStore.parse("# 注释\n\n TOKEN =a=b \nEMPTY=\n").getOrThrow()
        assertEquals(mapOf("TOKEN" to "a=b ", "EMPTY" to ""), vars)
        assertEquals("2", ProjectEnvStore.parse("A=1\nnot a var\n").exceptionOrNull()!!.message)
        assertEquals("1", ProjectEnvStore.parse("HOME=/tmp").exceptionOrNull()!!.message)
        assertEquals(vars, ProjectEnvStore.parse(ProjectEnvStore.format(vars)).getOrThrow())
    }
}
