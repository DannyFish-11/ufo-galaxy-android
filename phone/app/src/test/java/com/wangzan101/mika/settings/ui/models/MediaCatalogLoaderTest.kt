package com.wangzan101.mika.settings.ui.models

import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ListFailure
import com.wangzan101.mika.core.model.ListedModel
import com.wangzan101.mika.core.model.ModelListResult
import com.wangzan101.mika.settings.AesGcmKeyCipher
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.connect
import com.wangzan101.mika.settings.save
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

@OptIn(ExperimentalCoroutinesApi::class)
class MediaCatalogLoaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store(lister: suspend (ProviderConfig.Kind, String, String?, Map<String, String>) -> ModelListResult): ProviderStore {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return ProviderStore(tmp.root, AesGcmKeyCipher { key }, modelLister = lister)
    }

    @Test fun ensureListedOnlyFetchesProvidersWithoutCachedModels() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val requested = mutableListOf<String>()
        val s = store { _, url, _, _ ->
            requested += url
            ModelListResult.Ok(listOf(ListedModel("flux-pro", imageOutput = true)))
        }
        s.save(
            ProviderConfig("old-1", ProviderConfig.Kind.OpenAiCompat, "https://a.test/v1", "m", Capabilities(true, false, 64_000, false), "Uncached"),
            "k1",
        )
        val uncached = s.providers.value.single()
        assertNull(uncached.models)
        val emptyCached = s.connect("Empty", ProviderConfig.Kind.OpenAiCompat, "https://b.test/v1", "k2", emptyList())
        val cached = s.connect("Cached", ProviderConfig.Kind.OpenAiCompat, "https://c.test/v1", "k3", listOf(ListedModel("dall-e-3")))

        val loader = MediaCatalogLoader(s, this, io = dispatcher, formatFailure = { it.message })
        loader.ensureListed(listOf(uncached, emptyCached, cached))
        advanceUntilIdle()

        assertEquals(listOf("https://a.test/v1"), requested)
        assertEquals(listOf("flux-pro"), s.provider(uncached.id)!!.models!!.map { it.id })
        assertEquals(ListState.Idle, loader.listing.value[uncached.id])
    }

    @Test fun refreshProviderHandlesNotSupportedAndErrorsCleanly() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var nextResult: ModelListResult = ModelListResult.Failed(ListFailure.NotSupported)
        val s = store { _, _, _, _ -> nextResult }
        val p = s.connect("Relay", ProviderConfig.Kind.OpenAiCompat, "https://relay.test/v1", "k", listOf(ListedModel("old-img")))
        val loader = MediaCatalogLoader(s, this, io = dispatcher, formatFailure = { it.reason.name })

        loader.refreshProvider(p)
        advanceUntilIdle()
        assertEquals(emptyList<ListedModel>(), s.provider(p.id)!!.models)
        assertEquals(ListState.Idle, loader.listing.value[p.id])

        nextResult = ModelListResult.Failed(ListFailure.Auth)
        loader.refreshProvider(s.provider(p.id)!!)
        advanceUntilIdle()
        assertEquals(ListState.Failed("Auth"), loader.listing.value[p.id])
    }

    @Test fun refreshServicePopulatesSessionModelsForLegacyService() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val s = store { _, _, _, _ ->
            ModelListResult.Ok(listOf(ListedModel("gpt-image-1"), ListedModel("flux-1.1-pro")))
        }
        val loader = MediaCatalogLoader(s, this, io = dispatcher, formatFailure = { it.message })

        loader.refreshService("image-service-1", ProviderConfig.Kind.OpenAiCompat, "https://legacy.test/v1", "k")
        advanceUntilIdle()

        assertEquals(listOf("gpt-image-1", "flux-1.1-pro"), loader.serviceModels.value["image-service-1"]?.map { it.id })
        assertEquals(ListState.Idle, loader.listing.value["image-service-1"])
        assertTrue(s.providers.value.isEmpty())
    }
}
