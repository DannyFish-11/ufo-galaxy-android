package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.KlingVideo
import com.wangzan101.mika.core.model.ListedModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

class MediaModelOptionsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun imageCandidatesMergePresetsAndCatalogWhileFilteringOutUnrelatedModels() {
        val listed = listOf(
            ListedModel("gpt-4o"),
            ListedModel("gpt-image-1"),
            ListedModel("gpt-image-1.5"),
            ListedModel("dall-e-3"),
            ListedModel("black-forest-labs/FLUX.1-dev"),
            ListedModel("gemini-3-pro-image-preview"),
            ListedModel("nano-banana-pro"),
            ListedModel("my-custom-draw", imageOutput = true),
            ListedModel("text-embedding-3-large"),
            ListedModel("whisper-1"),
            ListedModel("tts-1"),
            ListedModel("omni-moderation-latest"),
            ListedModel("sora-2"),
            ListedModel("wan2.7-t2v"),
            ListedModel("grok-imagine-video"),
            ListedModel("bge-reranker", chat = false),
            ListedModel("ep-20260101-custom"),
        )
        val result = MediaModelOptions.resolve(
            kind = MediaKind.Image,
            recommended = listOf("gpt-image-1", "gpt-image-1-mini"),
            listed = listed,
        )
        assertEquals(
            listOf(
                "gpt-image-1",
                "gpt-image-1-mini",
                "gpt-image-1.5",
                "dall-e-3",
                "black-forest-labs/FLUX.1-dev",
                "gemini-3-pro-image-preview",
                "nano-banana-pro",
                "my-custom-draw",
            ),
            result.primary,
        )
        assertEquals(listOf("gpt-4o", "ep-20260101-custom"), result.others)
    }

    @Test fun videoCandidatesMergeBackendModelsAndCatalogWithoutImageOrAudioNoise() {
        val listed = listOf(
            ListedModel("gpt-4o"),
            ListedModel("gpt-image-1"),
            ListedModel("wan2.7-image"),
            ListedModel("grok-imagine-image"),
            ListedModel("sora-2"),
            ListedModel("sora-2-pro"),
            ListedModel("doubao-seedance-2-5-260628"),
            ListedModel("Wan-AI/Wan2.1-T2V-14B"),
            ListedModel("Lightricks/LTX-Video"),
            ListedModel("THUDM/CogVideoX-5b"),
            ListedModel("veo-3.0-generate-preview"),
            ListedModel("custom-clip-v1", videoOutput = true),
            ListedModel("whisper-1"),
            ListedModel("text-embedding-v3"),
            ListedModel("ep-20260101-vid"),
        )
        val result = MediaModelOptions.resolve(
            kind = MediaKind.Video,
            recommended = listOf("sora-2", "sora-2-pro"),
            listed = listed,
        )
        assertEquals(
            listOf(
                "sora-2",
                "sora-2-pro",
                "doubao-seedance-2-5-260628",
                "Wan-AI/Wan2.1-T2V-14B",
                "Lightricks/LTX-Video",
                "THUDM/CogVideoX-5b",
                "veo-3.0-generate-preview",
                "custom-clip-v1",
            ),
            result.primary,
        )
        assertEquals(listOf("gpt-4o", "ep-20260101-vid"), result.others)
    }

    @Test fun selectedManualOrOtherModelIsPromotedIntoPrimaryWithoutDuplication() {
        val listed = listOf(
            ListedModel("flux-pro"),
            ListedModel("ep-20260101-art"),
            ListedModel("gpt-4o"),
        )
        val fromOthers = MediaModelOptions.resolve(MediaKind.Image, emptyList(), listed, selected = "ep-20260101-art")
        assertEquals(listOf("flux-pro", "ep-20260101-art"), fromOthers.primary)
        assertEquals(listOf("gpt-4o"), fromOthers.others)

        val manual = MediaModelOptions.resolve(MediaKind.Image, emptyList(), listed, selected = "  typed-model  ")
        assertEquals(listOf("flux-pro", "typed-model"), manual.primary)
        assertEquals(listOf("ep-20260101-art", "gpt-4o"), manual.others)
    }

    @Test fun visibleSearchCoversOthersAndKeepsSelectedVisibleWhenTruncated() {
        val candidates = MediaModelCandidates(
            primary = listOf("img-1", "img-2", "img-3", "img-4"),
            others = listOf("ep-secret-painter", "gpt-4o"),
        )

        val defaultView = MediaModelOptions.visible(candidates, query = "", showAll = false)
        assertEquals(listOf("img-1", "img-2", "img-3", "img-4"), defaultView.shown)
        assertEquals(0, defaultView.hiddenCount)
        assertTrue(defaultView.canShowAll)

        val expanded = MediaModelOptions.visible(candidates, query = "", showAll = true)
        assertEquals(6, expanded.shown.size)
        assertFalse(expanded.canShowAll)

        val searched = MediaModelOptions.visible(candidates, query = "PAINTER", showAll = false)
        assertEquals(listOf("ep-secret-painter"), searched.shown)
        assertFalse(searched.canShowAll)

        val truncated = MediaModelOptions.visible(candidates, query = "", showAll = false, selected = "img-4", maxItems = 3)
        assertEquals(listOf("img-4", "img-1", "img-2"), truncated.shown)
        assertEquals(1, truncated.hiddenCount)
    }

    @Test fun filterStaysVisibleWhileNonEmptyEvenWhenCandidateCountDropsToThreshold() {
        assertFalse(MediaModelOptions.showFilter(MediaModelOptions.FILTER_FROM, ""))
        assertTrue(MediaModelOptions.showFilter(MediaModelOptions.FILTER_FROM + 1, ""))
        assertTrue(MediaModelOptions.showFilter(MediaModelOptions.FILTER_FROM, "custom-model"))
        assertTrue(MediaModelOptions.showFilter(0, "custom-model"))
        assertTrue(MediaModelOptions.showFilter(MediaModelOptions.FILTER_FROM, " "))
    }

    @Test fun presetImageModelsMatchesOfficialOrVendorDialectAndLeavesGenericRelayEmpty() {
        assertTrue(MediaModelOptions.presetImageModels(ImageProtocol.OpenAiImages, "https://relay.example.com/v1").isEmpty())
        assertTrue(MediaModelOptions.presetImageModels(ImageProtocol.GeminiImage, "https://proxy.example.com").isEmpty())
        assertTrue("gpt-image-1" in MediaModelOptions.presetImageModels(ImageProtocol.OpenAiImages, "https://api.openai.com/v1"))
        assertTrue("wan2.7-image" in MediaModelOptions.presetImageModels(ImageProtocol.DashScope, "https://dashscope.aliyuncs.com/compatible-mode/v1"))
        assertTrue("cogview-4-250304" in MediaModelOptions.presetImageModels(ImageProtocol.Zhipu, "https://relay.example.com/v4"))
    }

    @Test fun klingOffersBothStandardAndFlashModelsWithStandardFirst() {
        assertEquals(listOf("kling-4.0", "kling-4.0-flash"), KlingVideo.models)
    }

    @Test fun providerStorePersistsMediaOutputFlagsOnListedModels() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher = AesGcmKeyCipher { key }
        val store = ProviderStore(tmp.root, cipher)
        val p = store.connect(
            "Relay", ProviderConfig.Kind.OpenAiCompat, "https://relay.example.com/v1", "sk-1",
            listOf(
                ListedModel("draw-1", imageOutput = true),
                ListedModel("clip-1", videoOutput = true),
                ListedModel("plain-1"),
            ),
        )
        val reloaded = ProviderStore(tmp.root, cipher).provider(p.id)!!
        val byId = reloaded.models!!.associateBy { it.id }
        assertEquals(true, byId.getValue("draw-1").imageOutput)
        assertEquals(null, byId.getValue("draw-1").videoOutput)
        assertEquals(true, byId.getValue("clip-1").videoOutput)
        assertEquals(null, byId.getValue("clip-1").imageOutput)
        assertEquals(null, byId.getValue("plain-1").imageOutput)
        assertEquals(null, byId.getValue("plain-1").videoOutput)
    }
}
