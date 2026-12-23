package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.ImageAspect
import com.wangzan101.mika.core.model.ListedModel
import com.wangzan101.mika.settings.FeatureFlagsCapsuleTest.MemoryPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageModelSettingsTest {
    @get:Rule val tmp = TemporaryFolder()

    /** 把明文倒过来当「加密」:够看出存下的不是原文。 */
    private val reverse = object : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain.reversedArray()
        override fun decrypt(data: ByteArray) = data.reversedArray()
    }

    @Test fun choosingAServiceAndModelTurnsImagesOn() {
        val settings = ImageModelSettings(MemoryPrefs())
        assertFalse(settings.state.value.active)
        settings.setChoice(ImageChoice("p1", "", ImageProtocol.OpenAiImages))
        assertFalse(settings.state.value.active)
        settings.setChoice(ImageChoice("p1", "gpt-image-1", ImageProtocol.OpenAiImages))
        assertTrue(settings.state.value.active)
        settings.setChoice(null)
        assertFalse(settings.state.value.active)
    }

    @Test fun oldSettingsWithTheSwitchOffKeepTheirChoice() {
        val prefs = MemoryPrefs()
        prefs.edit().putString(
            "image_settings",
            """{"enabled":false,"maxPerTask":3,"supportsEdit":false,"providerId":"p1","model":"m","protocol":"openai-images"}""",
        ).commit()
        val state = ImageModelSettings(prefs).state.value
        assertEquals(ImageChoice("p1", "m", ImageProtocol.OpenAiImages), state.choice)
        assertTrue(state.active)
    }

    /** 以前在图片页自己添加的服务:存下的选择和加密的 Key 照样读回来,能删。 */
    private fun oldService(prefs: MemoryPrefs, id: String, protocol: ImageProtocol, model: String, key: String) {
        prefs.edit().putString("image_settings",
            """{"providerId":"$id","model":"$model","protocol":"${protocol.wire}","services":[{"id":"$id","name":"Relay","baseUrl":"https://relay.test/v1","protocol":"${protocol.wire}"}]}""",
        ).commit()
        MediaServiceKeys(prefs, "image_service_keys", reverse).set(id, key)
    }

    @Test fun oldAddedServiceIsReadWithItsKeyAndCanBeRemoved() {
        val prefs = MemoryPrefs()
        oldService(prefs, "image-service-1", ImageProtocol.GeminiImage, "img-1", " sk-abc ")
        assertFalse(prefs.getString("image_service_keys", "")!!.contains("sk-abc"))

        val settings = ImageModelSettings(prefs, reverse)
        val s = ImageService("image-service-1", "Relay", "https://relay.test/v1", ImageProtocol.GeminiImage)
        assertEquals(listOf(s), settings.state.value.services)
        assertEquals(ImageChoice(s.id, "img-1", ImageProtocol.GeminiImage), settings.state.value.choice)
        assertEquals("sk-abc", settings.serviceKey(s.id))

        settings.removeService(s.id)
        assertTrue(settings.state.value.services.isEmpty())
        assertNull(settings.state.value.choice)
        assertNull(settings.serviceKey(s.id))
    }

    @Test fun badJsonFallsBackToDefaults() {
        val prefs = MemoryPrefs()
        prefs.edit().putString("image_settings", "not json").commit()
        assertNull(ImageModelSettings(prefs).state.value.choice)
    }

    @Test fun capabilitiesFollowTheProtocolAndAlwaysAllowEdits() {
        val settings = ImageModelSettings(MemoryPrefs())
        assertNull(settings.capabilities())
        settings.setChoice(ImageChoice("p", "gpt-image-1", ImageProtocol.OpenAiImages))
        val openAi = settings.capabilities()!!
        assertTrue(openAi.supportsEdit)
        assertTrue(ImageAspect.Portrait in openAi.aspects)
        assertFalse(ImageAspect.Tall in openAi.aspects)
        settings.setChoice(ImageChoice("p", "gemini-x-image", ImageProtocol.GeminiImage))
        assertTrue(settings.capabilities()!!.supportsEdit)
        assertTrue(ImageAspect.Wide in settings.capabilities()!!.aspects)
    }

    @Test fun onlyProvidersThatCanMakePicturesBuildAnImageModel() {
        val store = ProviderStore(tmp.root, AesGcmKeyCipher { error("No credentials in this fixture") })
        val compat = store.connect("Mixed", ProviderConfig.Kind.OpenAiCompat, "https://example.test/v1", null, listOf(ListedModel("image-model")))
        val anthropic = store.connect("Claude", ProviderConfig.Kind.Anthropic, "https://anthropic.test", null, listOf(ListedModel("c")))
        assertTrue(compat.canGenerateImages())
        assertFalse(anthropic.canGenerateImages())
        assertEquals(ImageProtocol.OpenAiImages, compat.imageProtocol())
        // 认得出是哪一家时照服务商表:接口一样是 OpenAI 兼容,只能聊天的不算能出图
        val deepSeek = store.connect("DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com", null, listOf(ListedModel("deepseek-chat")))
        val gemini = store.connect("Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com", null, listOf(ListedModel("g")))
        assertFalse(deepSeek.canGenerateImages())
        assertTrue(gemini.canGenerateImages())
        assertEquals(ImageProtocol.GeminiImage, gemini.imageProtocol())

        val settings = ImageModelSettings(MemoryPrefs())
        settings.setChoice(ImageChoice(compat.id, "image-model", ImageProtocol.OpenAiImages))
        val caps = settings.capabilities()!!
        assertEquals("image-model", store.imageModel(ImageChoice(compat.id, "image-model", ImageProtocol.OpenAiImages), caps)?.name)
        assertEquals("custom", store.imageModel(ImageChoice(compat.id, "custom", ImageProtocol.OpenAiImages), caps)?.name)
        assertNull(store.imageModel(ImageChoice(anthropic.id, "c", ImageProtocol.OpenAiImages), caps))
    }

    @Test fun oldAddedServiceBuildsAnImageModelWithoutBeingAProvider() {
        val store = ProviderStore(tmp.root, AesGcmKeyCipher { error("No credentials in this fixture") })
        val prefs = MemoryPrefs()
        oldService(prefs, "image-service-1", ImageProtocol.OpenAiImages, "flux", "k")
        val settings = ImageModelSettings(prefs, reverse)
        val model = store.imageModel(settings.state.value.choice!!, settings.capabilities()!!, settings)
        assertEquals("flux", model?.name)
        assertTrue(store.providers.value.isEmpty())
    }
}
