package com.wangzan101.mika.voice.ui

import com.wangzan101.mika.voice.model.MemoryVoiceCatalogBackend
import com.wangzan101.mika.voice.model.VoiceAccount
import com.wangzan101.mika.voice.model.VoiceAccountManager
import com.wangzan101.mika.voice.model.VoiceCatalogStore
import com.wangzan101.mika.voice.model.VoiceCredentialStore
import com.wangzan101.mika.voice.model.VoiceCredentials
import com.wangzan101.mika.voice.model.testCredentialStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「新建语音专用账号」:账号名是给人看的,常是中文、带空格;凭据编号只收 `[A-Za-z0-9._:-]`。
 * 以前直接拿账号名当编号,填了 Key 一保存就在点按里抛 IllegalArgumentException(闪退)。
 */
class OwnedVoiceAccountSaveTest {
    private val names = listOf("豆包实时语音", "阿里 Token Plan", "my voice/v1", "语音😀", "x".repeat(300), "volc-live")

    @Test fun `any account name saves its key and app id and reads them back`() {
        val store = testCredentialStore()
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        val manager = VoiceAccountManager(catalog, store)
        names.forEach { name ->
            val service = ownedVoiceService(name)
            manager.saveVoiceAccount(service, VoiceCredentials(apiKey = "k-$name", appId = "123456789"))
            val secretId = (service.account as VoiceAccount.VoiceOwned).secretId
            assertTrue(secretId, VoiceCredentialStore.validSecretId(secretId))
            assertEquals(name.trim(), catalog.state.value.services.single { it.id == service.id }.name)
            val read = store.read(secretId)!!
            assertEquals("k-$name", read.apiKey)
            assertEquals("123456789", read.appId)
        }
    }

    @Test fun `names that were already valid keep their credential id, others never collide`() {
        // 以前能存下的英文名照旧用原编号,已存的 Key 还找得到
        assertEquals("volc-live", (ownedVoiceService(" volc-live ").account as VoiceAccount.VoiceOwned).secretId)
        val ids = (names + listOf("豆包实时语音2", "my voice_v1", "my_voice/v1")).map {
            (ownedVoiceService(it).account as VoiceAccount.VoiceOwned).secretId
        }
        assertEquals(ids.size, ids.toSet().size)
    }
}
