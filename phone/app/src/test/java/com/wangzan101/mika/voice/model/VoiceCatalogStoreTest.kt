package com.wangzan101.mika.voice.model

import com.wangzan101.mika.voice.SpeechEngineSpec
import com.wangzan101.mika.voice.model.adapters.FakeOnDeviceBackend
import com.wangzan101.mika.voice.model.adapters.installTestPack
import com.wangzan101.mika.voice.model.adapters.testOnDeviceAdapter
import com.wangzan101.mika.voice.model.adapters.testPackEntry
import com.wangzan101.mika.voice.ondevice.OnDeviceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCatalogStoreTest {
    @Test
    fun `removing a custom think backup frees its slot even while using the main model`() {
        val backend = MemoryVoiceCatalogBackend()
        val store = VoiceCatalogStore(backend)
        store.setCallStyle(think = ThinkModel.Main)
        store.setThinkOwnModel("primary")
        val backups = List(VoiceSelections.MAX_THINK_FALLBACKS) { "backup-$it" }
        backups.forEach { assertTrue(store.addThinkFallback(it)) }
        assertFalse(store.addThinkFallback("new"))

        store.reconcileProviderModels { it != backups[1] }
        val reloaded = VoiceCatalogStore(backend)
        assertTrue(reloaded.addThinkFallback("new"))
        val selections = reloaded.state.value.selections
        assertEquals(ThinkModel.Main, selections.think)
        assertEquals("primary", selections.thinkOwnConfigId)
        assertEquals(backups - backups[1] + "new", selections.thinkOwnFallbacks)
    }

    @Test
    fun `repair clears a deleted primary without activating disabled backups`() {
        val store = VoiceCatalogStore(MemoryVoiceCatalogBackend())
        store.setCallStyle(think = ThinkModel.Own)
        store.setThinkUseFallbackChain(false)
        store.setThinkOwnModel("gone")
        assertTrue(store.addThinkFallback("backup"))
        store.reconcileProviderModels { it == "backup" }
        val selections = store.state.value.selections
        assertNull(selections.thinkOwnConfigId)
        assertEquals(listOf("backup"), selections.thinkOwnFallbacks)
        assertFalse(selections.thinkUseFallbackChain)
    }

    @Test
    fun `same model keeps STT and TTS bindings independent`() {
        val store = VoiceCatalogStore(FakeBackend())
        store.upsertService(testService)
        store.upsertModel(testModel(stt = sttBinding, tts = ttsBinding))

        assertEquals(sttBinding, store.requireModel(sttRef).stt)
        assertEquals(ttsBinding, store.requireModel(ttsRef).tts)
        assertEquals(setOf(VoiceCapability.STT, VoiceCapability.TTS), store.requireModel(sttRef).capabilities)
    }

    @Test
    fun `selections survive reload without conflating capabilities`() {
        val backend = FakeBackend()
        val store = VoiceCatalogStore(backend)
        store.upsertService(testService)
        store.upsertModel(testModel(stt = sttBinding, tts = ttsBinding, realtime = realtimeBinding))
        store.setSttSelection(SttSelection.Model(sttRef))
        store.setTtsSelection(ttsRef)
        store.setRealtimeSelection(realtimeRef)

        val restored = VoiceCatalogStore(backend)
        assertEquals(SttSelection.Model(sttRef), restored.state.value.selections.stt)
        assertEquals(ttsRef, restored.state.value.selections.tts)
        assertEquals(realtimeRef, restored.state.value.selections.realtime)

        restored.setSttSelection(SttSelection.Off)
        assertEquals(SttSelection.Off, VoiceCatalogStore(backend).state.value.selections.stt)
        restored.setSttSelection(SttSelection.Auto)
        assertEquals(SttSelection.Auto, VoiceCatalogStore(backend).state.value.selections.stt)
        restored.setSttSelection(SttSelection.Model(systemSttRef))
        assertEquals(SttSelection.Model(systemSttRef), VoiceCatalogStore(backend).state.value.selections.stt)
        assertTrue(restored.state.value.services.none { it.id == "android-system" })
    }

    @Test
    fun `idle hang-up defaults to five minutes, keeps a custom value, clamps it and can be turned off`() {
        val backend = FakeBackend()
        val store = VoiceCatalogStore(backend)
        assertEquals(5, store.state.value.selections.idleMinutes)
        store.setCallStyle(idleMinutes = 37)
        assertEquals(37, VoiceCatalogStore(backend).state.value.selections.idleMinutes)
        store.setCallStyle(idleMinutes = 999)
        assertEquals(VoiceSelections.MAX_IDLE_MINUTES, store.state.value.selections.idleMinutes)
        store.setCallStyle(idleMinutes = VoiceSelections.NEVER_IDLE)
        assertEquals(VoiceSelections.NEVER_IDLE, VoiceCatalogStore(backend).state.value.selections.idleMinutes)
        store.setCallStyle(bargeIn = false)
        assertEquals("改别的不碰它", VoiceSelections.NEVER_IDLE, store.state.value.selections.idleMinutes)
    }

    @Test
    fun `changing one binding invalidates only that capability verification`() {
        val (store, backend) = populatedStore()
        store.markVerification(sttRef, VoiceVerification.Verified)
        store.markVerification(ttsRef, VoiceVerification.Verified)

        store.upsertModel(testModel(stt = sttBinding.copy(endpoint = "https://new.example"), tts = ttsBinding))

        assertEquals(VoiceVerification.Unverified, store.verification(sttRef))
        assertEquals(VoiceVerification.Verified, store.verification(ttsRef))
        assertEquals(VoiceVerification.Verified, VoiceCatalogStore(backend).verification(ttsRef))
    }

    @Test
    fun `corrupt migrated catalog fails instead of resetting choices`() {
        val backend = FakeBackend("{broken")
        val store = VoiceCatalogStore(backend, migrated = true)

        assertTrue(store.state.value.error is VoiceCatalogError.ReadFailed)
        assertTrue(store.state.value.legacyMigrationComplete)
        assertNull(store.state.value.selections.tts)
        assertEquals("{broken", store.state.value.rawSnapshot)
        assertEquals("{broken", backend.value)
        assertEquals(0, backend.writeAttempts)
    }

    @Test
    fun `corrupt pre-migration catalog leaves legacy mode active and raw data untouched`() {
        val backend = FakeBackend("{broken")
        val store = VoiceCatalogStore(backend)

        assertTrue(store.state.value.error is VoiceCatalogError.ReadFailed)
        assertFalse(store.state.value.legacyMigrationComplete)
        assertEquals("{broken", store.state.value.rawSnapshot)
        assertThrows(IllegalStateException::class.java) { store.setSttSelection(SttSelection.Off) }
        assertEquals("{broken", backend.value)
        assertEquals(0, backend.writeAttempts)
    }

    @Test
    fun `unknown protocol preserves raw catalog and exposes UnsupportedSchema`() {
        val (seed, seedBackend) = populatedStore()
        seed.setSttSelection(SttSelection.Model(sttRef))
        seed.setTtsSelection(ttsRef)
        val known = seedBackend.value!!
        val unknown = known.replace("\"OpenAiSpeech\"", "\"FutureTts\"")
        assertNotEquals(known, unknown)
        val backend = FakeBackend(unknown)

        val store = VoiceCatalogStore(backend, migrated = true)

        assertTrue(store.state.value.error is VoiceCatalogError.UnsupportedSchema)
        assertEquals(unknown, store.state.value.rawSnapshot)
        assertEquals(listOf(testService), store.state.value.services)
        assertEquals(1, store.state.value.models.size)
        assertEquals(SttSelection.Model(sttRef), store.state.value.selections.stt)
        assertEquals(ttsRef, store.state.value.selections.tts)
        assertNotEquals(SttSelection.Auto, store.state.value.selections.stt)
        assertThrows(IllegalStateException::class.java) { store.setTtsSelection(null) }
        assertEquals(unknown, backend.value)
        assertEquals(0, backend.writeAttempts)
    }

    @Test
    fun `failed write leaves disk and published state unchanged`() {
        val (store, backend) = populatedStore()
        val before = store.state.value
        val rawBefore = backend.value
        val attemptsBefore = backend.writeAttempts
        backend.failWrites = true

        assertThrows(IllegalStateException::class.java) { store.setTtsSelection(ttsRef) }

        assertSame(before, store.state.value)
        assertEquals(rawBefore, backend.value)
        assertEquals(attemptsBefore + 1, backend.writeAttempts)
    }

    @Test
    fun `deleting a model clears its selections and verification in one snapshot`() {
        val (store, backend) = populatedStore()
        store.setSttSelection(SttSelection.Model(sttRef))
        store.setTtsSelection(ttsRef)
        store.markVerification(sttRef, VoiceVerification.Verified)
        val attemptsBefore = backend.writeAttempts

        store.deleteModel(ttsRef)

        assertTrue(store.state.value.models.isEmpty())
        assertEquals(listOf(testService), store.state.value.services)
        assertEquals(SttSelection.Off, store.state.value.selections.stt)
        assertNull(store.state.value.selections.tts)
        assertEquals(VoiceVerification.Unverified, store.verification(sttRef))
        assertEquals(attemptsBefore + 1, backend.writeAttempts)
    }

    @Test
    fun `replaceAfterMigration validates and persists the complete snapshot once`() {
        val backend = FakeBackend()
        val store = VoiceCatalogStore(backend)
        val snapshot = VoiceCatalogSnapshot(
            services = listOf(testService),
            models = listOf(testModel(stt = sttBinding, tts = ttsBinding)),
            selections = VoiceSelections(SttSelection.Model(sttRef), ttsRef, null),
            verifications = listOf(VoiceVerificationRecord(sttRef, VoiceVerification.Verified)),
            legacyMigrationComplete = true,
        )

        store.replaceAfterMigration(snapshot)

        assertEquals(1, backend.writeAttempts)
        assertTrue(backend.value!!.contains("\"schemaVersion\":1"))
        assertTrue(backend.value!!.contains("\"legacyMigrationComplete\":true"))
        val restored = VoiceCatalogStore(backend)
        assertTrue(restored.state.value.legacyMigrationComplete)
        assertEquals(snapshot.services, restored.state.value.services)
        assertEquals(snapshot.models, restored.state.value.models)
        assertEquals(snapshot.selections, restored.state.value.selections)
        assertEquals(VoiceVerification.Verified, restored.verification(sttRef))
        assertNull(restored.state.value.error)
    }

    @Test
    fun `invalid capability selection is rejected before writing`() {
        val (store, backend) = populatedStore()
        val before = store.state.value
        val attemptsBefore = backend.writeAttempts

        assertThrows(IllegalArgumentException::class.java) { store.setTtsSelection(sttRef) }

        assertSame(before, store.state.value)
        assertEquals(attemptsBefore, backend.writeAttempts)
    }

    @Test
    fun `fallback chains persist, drop the primary and models that are gone`() {
        val backend = FakeBackend()
        val store = VoiceCatalogStore(backend)
        store.upsertService(testService)
        store.upsertModel(testModel(stt = sttBinding, tts = ttsBinding))
        store.upsertModel(VoiceModel("svc", "b", "B", stt = sttBinding, tts = ttsBinding))
        store.upsertModel(VoiceModel("svc", "c", "C", stt = sttBinding))
        store.upsertModel(VoiceModel("svc", "live", "Live", stt = SttBinding(SttProtocol.DoubaoStreaming)))
        val b = VoiceModelRef("svc", "b", VoiceCapability.STT)
        val c = VoiceModelRef("svc", "c", VoiceCapability.STT)
        store.setSttSelection(SttSelection.Model(sttRef))

        assertTrue(store.setFallback(VoiceCapability.STT, 0, b))
        assertTrue(store.setFallback(VoiceCapability.STT, 1, c))
        assertFalse("链头不能当自己的备援", store.setFallback(VoiceCapability.STT, 2, sttRef))
        assertFalse("流式识别进不了链", store.setFallback(VoiceCapability.STT, 2, VoiceModelRef("svc", "live", VoiceCapability.STT)))
        assertFalse("能力不对", store.setFallback(VoiceCapability.STT, 2, ttsRef))
        assertTrue(store.moveFallback(VoiceCapability.STT, 1, 0))
        assertFalse(store.moveFallback(VoiceCapability.STT, 1, 2))
        assertTrue(store.setFallback(VoiceCapability.TTS, 0, VoiceModelRef("svc", "b", VoiceCapability.TTS)))
        assertEquals(listOf(c, b), VoiceCatalogStore(backend).state.value.selections.sttFallbacks)

        store.setSttSelection(SttSelection.Model(c))
        assertEquals("新链头从链里拿掉", listOf(b), store.state.value.selections.sttFallbacks)

        store.deleteModel(VoiceModelRef("svc", "b", VoiceCapability.STT))
        val after = VoiceCatalogStore(backend).state.value.selections
        assertEquals(emptyList<VoiceModelRef>(), after.sttFallbacks)
        assertEquals(emptyList<VoiceModelRef>(), after.ttsFallbacks)
    }

    @Test
    fun `catalog written before fallback chains existed still loads with empty chains`() {
        val backend = FakeBackend()
        val store = VoiceCatalogStore(backend)
        store.upsertService(testService)
        store.upsertModel(testModel(stt = sttBinding, tts = ttsBinding))
        store.setTtsSelection(ttsRef)
        val old = backend.value!!.replace(Regex(""","?"(stt|tts|thinkOwn)Fallbacks":\[[^\]]*\]"""), "")
        assertFalse(old.contains("Fallbacks"))

        val restored = VoiceCatalogStore(FakeBackend(old))
        assertNull(restored.state.value.error)
        assertEquals(ttsRef, restored.state.value.selections.tts)
        assertEquals(emptyList<VoiceModelRef>(), restored.state.value.selections.ttsFallbacks)
    }

    @Test
    fun `deleting last model keeps the service and its key`() {
        val store = VoiceCatalogStore(FakeBackend())
        val service = VoiceService("owned", "Owned", VoiceAccount.VoiceOwned("secret-1"))
        val model = VoiceModel(service.id, "only", "Only", stt = sttBinding)
        val ref = VoiceModelRef(service.id, model.id, VoiceCapability.STT)
        store.upsertService(service)
        store.upsertModel(model)
        store.setSttSelection(SttSelection.Model(ref))

        store.deleteModel(ref)
        assertEquals(listOf(service), store.state.value.services)
        assertTrue(store.state.value.models.isEmpty())
        assertEquals(SttSelection.Off, store.state.value.selections.stt)
    }

    @Test
    fun `ordinary none service can be explicitly deleted with zero models`() {
        val store = VoiceCatalogStore(FakeBackend())
        store.upsertService(VoiceService("plain", "Plain", VoiceAccount.None))

        assertTrue(store.deleteServices(setOf("plain")))
        assertTrue(store.state.value.services.isEmpty())
    }

    @Test
    fun `protected services are rejected together without a catalog write`() {
        val backend = FakeBackend()
        val store = VoiceCatalogStore(backend)
        val protectedServices = listOf(
            VoiceService("provider", "Provider", VoiceAccount.ExistingProvider("chat")),
            VoiceService(SttSelectionController.SYSTEM_STT_SERVICE.id, "System", VoiceAccount.None),
            VoiceService(OnDeviceCatalog.SERVICE_ID, "On device", VoiceAccount.None),
        )
        protectedServices.forEach(store::upsertService)
        val before = store.state.value
        val writesBefore = backend.writeAttempts

        assertFalse(store.deleteServices(protectedServices.mapTo(mutableSetOf()) { it.id }))
        assertSame(before, store.state.value)
        assertEquals(writesBefore, backend.writeAttempts)
    }


    private data class Fixture(val store: VoiceCatalogStore, val backend: FakeBackend)

    private fun populatedStore(): Fixture {
        val backend = FakeBackend()
        val store = VoiceCatalogStore(backend)
        store.upsertService(testService)
        store.upsertModel(testModel(stt = sttBinding, tts = ttsBinding))
        return Fixture(store, backend)
    }

    private class FakeBackend(initial: String? = null) : VoiceCatalogBackend {
        var value: String? = initial
        var failWrites = false
        var writeAttempts = 0

        override fun read(): String? = value

        override fun write(value: String): Boolean {
            writeAttempts++
            if (failWrites) return false
            this.value = value
            return true
        }
    }

    private companion object {
        val testService = VoiceService("svc", "Service", VoiceAccount.ExistingProvider("provider-1"))
        val sttBinding = SttBinding(SttProtocol.AudioTranscriptions, endpoint = "https://stt.example")
        val ttsBinding = TtsBinding(TtsProtocol.OpenAiSpeech, endpoint = "https://tts.example")
        val realtimeBinding = RealtimeBinding(RealtimeProtocol.OpenAiRealtime, endpoint = "wss://realtime.example")
        val sttRef = VoiceModelRef("svc", "shared", VoiceCapability.STT)
        val ttsRef = VoiceModelRef("svc", "shared", VoiceCapability.TTS)
        val realtimeRef = VoiceModelRef("svc", "shared", VoiceCapability.REALTIME)
        val systemSttRef = VoiceModelRef("android-system", "system-stt", VoiceCapability.STT)

        fun testModel(stt: SttBinding? = null, tts: TtsBinding? = null, realtime: RealtimeBinding? = null) = VoiceModel(
            serviceId = "svc",
            id = "shared",
            displayName = "Shared model",
            stt = stt,
            tts = tts,
            realtime = realtime,
        )
    }

    @Test
    fun installVoicePackAddsServiceAndModel() {
        val backend = FakeBackend()
        val store = VoiceCatalogStore(backend)
        val entry = testPackEntry("sense")
        store.installVoicePack(entry)

        val restored = VoiceCatalogStore(backend).state.value
        assertEquals(listOf(OnDeviceCatalog.SERVICE), restored.services)
        val model = restored.models.single()
        assertEquals(OnDeviceCatalog.model(entry), model)
        assertEquals(SttBinding(SttProtocol.OnDevice, endpoint = "sense"), model.stt)
        assertEquals(VoiceModelOrigin.Builtin, model.origin)
        assertTrue(OnDeviceCatalog.isOnDevice(OnDeviceCatalog.ref("sense")))
        assertFalse(OnDeviceCatalog.isOnDevice(sttRef))
        // 再装一个包:同一个服务,不重复
        store.installVoicePack(testPackEntry("whisper"))
        assertEquals(1, store.state.value.services.size)
        assertEquals(2, store.state.value.models.size)
    }

    @Test
    fun removeSelectedPackFallsBackToAuto() {
        val store = VoiceCatalogStore(FakeBackend())
        store.installVoicePack(testPackEntry("sense"))
        store.setSttSelection(SttSelection.Model(OnDeviceCatalog.ref("sense")))

        store.removeVoicePack("sense")

        assertEquals("删掉选中的语音包回到「自动」,不是「关闭」", SttSelection.Auto, store.state.value.selections.stt)
        assertTrue(store.state.value.models.isEmpty())
    }

    @Test
    fun removePackDropsItFromFallbacks() {
        val store = VoiceCatalogStore(FakeBackend())
        store.upsertService(testService)
        store.upsertModel(testModel(stt = sttBinding))
        store.installVoicePack(testPackEntry("sense"))
        store.setSttSelection(SttSelection.Model(sttRef))
        assertTrue(store.setFallback(VoiceCapability.STT, 0, OnDeviceCatalog.ref("sense")))
        assertEquals(listOf(OnDeviceCatalog.ref("sense")), store.state.value.selections.sttFallbacks)

        store.removeVoicePack("sense")

        assertTrue(store.state.value.selections.sttFallbacks.isEmpty())
        assertEquals("没选它的不动", SttSelection.Model(sttRef), store.state.value.selections.stt)
    }

    @Test
    fun deleteModelStillSetsOff() {
        val store = VoiceCatalogStore(FakeBackend())
        store.upsertService(testService)
        store.upsertModel(testModel(stt = sttBinding))
        store.setSttSelection(SttSelection.Model(sttRef))

        store.deleteModel(sttRef)

        assertEquals(SttSelection.Off, store.state.value.selections.stt)
    }

    @Test
    fun missingPackKeepsSelectionAndReportsPackMissing() {
        val root = java.nio.file.Files.createTempDirectory("voice-models").toFile()
        try {
            val backend = FakeBackend()
            val entry = testPackEntry("sense")
            VoiceCatalogStore(backend).apply {
                upsertService(testService)
                upsertModel(testModel(stt = sttBinding))
                installVoicePack(entry)
                setSttSelection(SttSelection.Model(OnDeviceCatalog.ref("sense")))
                assertTrue(setFallback(VoiceCapability.STT, 0, sttRef))
            }
            // 从备份恢复:目录快照在,voice-models/ 不在
            val restored = VoiceCatalogStore(backend)
            val adapter = testOnDeviceAdapter(root, FakeOnDeviceBackend(), entry)
            val env = voiceTestEnvironment(
                restored, FakeVoiceProviderAccountSource(), registry = VoiceAdapterRegistry(sttAdapters = listOf(adapter)),
            )
            assertEquals(SttSelection.Model(OnDeviceCatalog.ref("sense")), restored.state.value.selections.stt)
            assertEquals(listOf(sttRef), restored.state.value.selections.sttFallbacks)
            assertThrows(VoiceModelError.PackMissing::class.java) { env.stt.spec(OnDeviceCatalog.ref("sense")) }

            // 文件回来了:不用重新选
            installTestPack(root, entry)
            assertEquals(SpeechEngineSpec.OnDevice("sense"), env.stt.spec(OnDeviceCatalog.ref("sense")))
            assertEquals(SttSelection.Model(OnDeviceCatalog.ref("sense")), restored.state.value.selections.stt)
        } finally {
            root.deleteRecursively()
        }
    }
}
