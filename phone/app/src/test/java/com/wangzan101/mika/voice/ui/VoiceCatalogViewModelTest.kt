package com.wangzan101.mika.voice.ui

import com.wangzan101.mika.core.model.TtsRequest
import com.wangzan101.mika.core.model.TtsResponse
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.voice.SpeechEvent
import com.wangzan101.mika.voice.SpeechSession
import com.wangzan101.mika.voice.model.FakeVoiceProviderAccountSource
import com.wangzan101.mika.voice.model.MemoryVoiceCatalogBackend
import com.wangzan101.mika.voice.model.SttBinding
import com.wangzan101.mika.voice.model.SttProtocol
import com.wangzan101.mika.voice.model.SttSelectionController
import com.wangzan101.mika.voice.model.TtsBinding
import com.wangzan101.mika.voice.model.TtsProtocol
import com.wangzan101.mika.voice.model.TtsSelectionController
import com.wangzan101.mika.voice.model.VoiceAccount
import com.wangzan101.mika.voice.model.VoiceAccountManager
import com.wangzan101.mika.voice.model.VoiceCapability
import com.wangzan101.mika.voice.model.VoiceCredentialBackend
import com.wangzan101.mika.voice.model.VoiceCredentialStore
import com.wangzan101.mika.voice.model.VoiceErrorCategory
import com.wangzan101.mika.voice.model.VoiceModel
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import com.wangzan101.mika.voice.model.VoiceModelError
import com.wangzan101.mika.voice.model.VoiceModelProbe
import com.wangzan101.mika.voice.model.VoiceModelRef
import com.wangzan101.mika.voice.model.VoiceService
import com.wangzan101.mika.voice.model.VoiceVerification
import com.wangzan101.mika.voice.model.VoiceCatalogStore
import com.wangzan101.mika.voice.model.voiceTestEnvironment
import com.wangzan101.mika.voice.model.voiceTestProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

private class FakeSession(flow: Flow<SpeechEvent>) : SpeechSession {
    override val events: Flow<SpeechEvent> = flow
    override val live = true
    override fun release() {}
    override fun cancel() {}
}

private class MemoryCredentialBackend : VoiceCredentialBackend {
    override fun read(secretId: String): String? = null
    override fun write(secretId: String, value: String): Boolean = true
    override fun delete(secretId: String) {}
}

private fun testStore(): VoiceCredentialStore = VoiceCredentialStore(
    MemoryCredentialBackend(),
    object : KeyCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain.reversedArray()
        override fun decrypt(data: ByteArray): ByteArray = data.reversedArray()
    },
)

class VoiceCatalogViewModelTest {
    private val ref = VoiceModelRef("provider:p1", "m1", VoiceCapability.STT)

    private fun environment(): VoiceModelEnvironment {
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.upsertService(VoiceService("provider:p1", "Provider", VoiceAccount.ExistingProvider("p1")))
        catalog.upsertModel(
            VoiceModel("provider:p1", "m1", "M1", stt = SttBinding(SttProtocol.AudioTranscriptions, endpoint = "https://old.example")),
        )
        return voiceTestEnvironment(catalog, FakeVoiceProviderAccountSource(voiceTestProvider()))
    }

    private fun viewModel(
        env: VoiceModelEnvironment,
        scope: CoroutineScope,
        io: CoroutineDispatcher,
        probe: VoiceModelProbe = VoiceModelProbe(
            env,
            startStt = { FakeSession(flowOf()) },
            synthesize = { _, _ -> TtsResponse(byteArrayOf(), "audio/wav") },
            connectRealtime = {},
        ),
        playAudio: suspend (ByteArray, String) -> Unit = { _, _ -> },
    ) = VoiceCatalogViewModel(env, VoiceAccountManager(env.catalog, testStore()), probe, scope, playAudio, io)

    /** 录音一直等着 [gate],放开后才说出「hello」。 */
    private fun gatedProbe(env: VoiceModelEnvironment, gate: CompletableDeferred<Unit>) = VoiceModelProbe(
        env,
        startStt = { FakeSession(flow { gate.await(); emit(SpeechEvent.Final("hello")) }) },
        synthesize = { _, _ -> TtsResponse(byteArrayOf(), "audio/wav") },
        connectRealtime = {},
    )

    @Test fun `late probe cannot verify changed configuration`() = runTest {
        val env = environment()
        val gate = CompletableDeferred<Unit>()
        val viewModel = viewModel(env, backgroundScope, StandardTestDispatcher(testScheduler), gatedProbe(env, gate))
        viewModel.verifyStt(ref)
        runCurrent()
        val model = env.catalog.requireModel(ref)
        env.catalog.upsertModel(model.copy(stt = model.stt!!.copy(endpoint = "https://new.example")))
        gate.complete(Unit)
        runCurrent()
        assertEquals(VoiceVerification.Unverified, env.catalog.verification(ref))
    }

    @Test fun `a stopped probe leaves verification unchanged`() = runTest {
        val env = environment()
        val gate = CompletableDeferred<Unit>()
        val viewModel = viewModel(env, backgroundScope, StandardTestDispatcher(testScheduler), gatedProbe(env, gate))
        viewModel.verifyStt(ref)
        runCurrent()
        viewModel.stopProbe(ref)
        gate.complete(Unit)
        runCurrent()
        assertEquals(VoiceVerification.Unverified, env.catalog.verification(ref))
    }

    @Test fun `verifyTts maps a synthesis failure`() = runTest {
        val env = environment()
        val probe = VoiceModelProbe(
            env,
            startStt = { FakeSession(flowOf()) },
            synthesize = { _, _ -> throw IOException("no network") },
            connectRealtime = {},
        )
        val viewModel = viewModel(env, backgroundScope, StandardTestDispatcher(testScheduler), probe)
        viewModel.verifyTts(ref, TtsRequest("hi"))
        runCurrent()
        val error = (viewModel.probeState(ref) as VoiceProbeUi.Failed).error
        assertEquals(VoiceErrorCategory.NETWORK, error.category)
    }

    @Test fun `verifyTts reports a playback failure distinctly from synthesis`() = runTest {
        val env = environment()
        val probe = VoiceModelProbe(
            env,
            startStt = { FakeSession(flowOf()) },
            synthesize = { _, _ -> TtsResponse(byteArrayOf(1), "audio/wav") },
            connectRealtime = {},
        )
        val viewModel = viewModel(
            env, backgroundScope, StandardTestDispatcher(testScheduler), probe,
            playAudio = { _, _ -> throw RuntimeException("boom") },
        )
        viewModel.verifyTts(ref, TtsRequest("hi"))
        runCurrent()
        val error = (viewModel.probeState(ref) as VoiceProbeUi.Failed).error
        assertEquals(VoiceErrorCategory.SYSTEM_UNAVAILABLE, error.category)
        assertEquals("Playback failed: boom", error.detail)
    }

    @Test fun `verifyStt records listening and verified probe state`() = runTest {
        val env = environment()
        val session = FakeSession(flowOf(SpeechEvent.Partial(stable = "hel", tail = "lo"), SpeechEvent.Final("hello")))
        val probe = VoiceModelProbe(
            env,
            startStt = { session },
            synthesize = { _, _ -> TtsResponse(byteArrayOf(), "audio/wav") },
            connectRealtime = {},
        )
        val viewModel = viewModel(env, backgroundScope, StandardTestDispatcher(testScheduler), probe)
        viewModel.verifyStt(ref)
        runCurrent()
        assertEquals(VoiceVerification.Verified, env.catalog.verification(ref))
        assertEquals(VoiceProbeUi.Verified, viewModel.probeState(ref))
    }

    @Test fun `probes flow publishes running and verified probe states`() = runTest {
        val env = environment()
        val session = FakeSession(flowOf(SpeechEvent.Partial(stable = "hel", tail = "lo"), SpeechEvent.Final("hello")))
        val probe = VoiceModelProbe(
            env,
            startStt = { session },
            synthesize = { _, _ -> TtsResponse(byteArrayOf(), "audio/wav") },
            connectRealtime = {},
        )
        val viewModel = viewModel(env, backgroundScope, StandardTestDispatcher(testScheduler), probe)
        val fingerprint = viewModel.probeFingerprint(ref)!!
        viewModel.verifyStt(ref)
        assertEquals(VoiceProbeUi.Running, viewModel.probes.value[fingerprint])
        runCurrent()
        assertEquals(VoiceProbeUi.Verified, viewModel.probes.value[fingerprint])
    }

    @Test fun `saveService and saveUnverified upsert while system entries are protected`() = runTest {
        val env = environment()
        val viewModel = viewModel(env, backgroundScope, StandardTestDispatcher(testScheduler))
        viewModel.saveService(VoiceService("local:x", "Local", VoiceAccount.None))
        viewModel.saveUnverified(VoiceModel("local:x", "m2", "M2", stt = SttBinding(SttProtocol.FunAsrStreaming)))
        assertNotNull(env.catalog.state.value.models.firstOrNull { it.id == "m2" })

        viewModel.deleteModel(SttSelectionController.SYSTEM_STT_REF)
        assertTrue(env.catalog.state.value.models.any { it.id == "system-stt" })

        viewModel.deleteModel(TtsSelectionController.SYSTEM_TTS_REF)
        assertTrue(env.catalog.state.value.models.any { it.id == "system-tts" })

        var deleteResult: Boolean? = null
        viewModel.deleteService(SttSelectionController.SYSTEM_STT_SERVICE.id) { deleteResult = it }
        assertEquals(false, deleteResult)
        assertTrue(env.catalog.state.value.services.any { it.id == "android-system" })
    }

    @Test fun `stopProbe cancels active listening and resets probe to idle`() = runTest {
        val env = environment()
        val session = FakeSession(kotlinx.coroutines.flow.flow {
            emit(SpeechEvent.Partial(stable = "", tail = ""))
            kotlinx.coroutines.awaitCancellation()
        })
        val probe = VoiceModelProbe(
            env,
            startStt = { session },
            synthesize = { _, _ -> TtsResponse(byteArrayOf(), "audio/wav") },
            connectRealtime = {},
        )
        var stoppedAudio = 0
        val vm = VoiceCatalogViewModel(
            environment = env,
            manager = VoiceAccountManager(env.catalog, testStore()),
            probe = probe,
            scope = backgroundScope,
            playAudio = { _, _ -> },
            io = StandardTestDispatcher(testScheduler),
            onStopAudio = { stoppedAudio++ },
        )
        vm.verifyStt(ref)
        runCurrent()
        assertEquals(VoiceProbeUi.Listening(""), vm.probeState(ref))

        vm.stopProbe(ref)
        runCurrent()
        assertEquals(VoiceProbeUi.Idle, vm.probeState(ref))
        assertTrue(stoppedAudio >= 1)
    }

    @Test fun `stopAllProbes cancels active probe and resets state to idle`() = runTest {
        val env = environment()
        val session = FakeSession(kotlinx.coroutines.flow.flow {
            emit(SpeechEvent.Partial(stable = "", tail = ""))
            kotlinx.coroutines.awaitCancellation()
        })
        val probe = VoiceModelProbe(
            env,
            startStt = { session },
            synthesize = { _, _ -> TtsResponse(byteArrayOf(), "audio/wav") },
            connectRealtime = {},
        )
        val vm = viewModel(env, backgroundScope, StandardTestDispatcher(testScheduler), probe)
        vm.verifyStt(ref)
        runCurrent()
        assertTrue(vm.probeState(ref).isActive)

        vm.stopAllProbes()
        runCurrent()
        assertEquals(VoiceProbeUi.Idle, vm.probeState(ref))
    }

    @Test fun `verifyTts reports Playing while playAudioWithStatus is active`() = runTest {
        val env = environment()
        val ttsRef = VoiceModelRef("provider:p1", "m1-tts", VoiceCapability.TTS)
        env.catalog.upsertModel(VoiceModel("provider:p1", "m1-tts", "M1", tts = TtsBinding(TtsProtocol.OpenAiSpeech)))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val probe = VoiceModelProbe(
            env,
            startStt = { FakeSession(flowOf()) },
            synthesize = { _, _ -> TtsResponse(byteArrayOf(1, 2), "audio/wav") },
            connectRealtime = {},
        )
        val vm = VoiceCatalogViewModel(
            environment = env,
            manager = VoiceAccountManager(env.catalog, testStore()),
            probe = probe,
            scope = backgroundScope,
            playAudio = { _, _ -> },
            io = StandardTestDispatcher(testScheduler),
            playAudioWithStatus = { _, _, onStarted ->
                onStarted()
                gate.await()
            },
        )
        vm.verifyTts(ttsRef, TtsRequest("hi"))
        runCurrent()
        assertEquals(VoiceProbeUi.Playing, vm.probeState(ttsRef))

        gate.complete(Unit)
        runCurrent()
        assertEquals(VoiceProbeUi.Verified, vm.probeState(ttsRef))
    }

    @Test fun `SttSilencePolicy evaluates timeouts and minimum recording window`() {
        assertEquals(
            SttSilenceDecision.Continue,
            SttSilencePolicy.evaluate(heardSpeech = false, silenceElapsedMs = 5_999L, totalElapsedMs = 5_999L),
        )
        assertEquals(
            SttSilenceDecision.NoSpeechTimeout,
            SttSilencePolicy.evaluate(heardSpeech = false, silenceElapsedMs = 6_000L, totalElapsedMs = 6_000L),
        )
        assertEquals(
            SttSilenceDecision.Continue,
            SttSilencePolicy.evaluate(heardSpeech = true, silenceElapsedMs = 1_600L, totalElapsedMs = 899L),
        )
        assertEquals(
            SttSilenceDecision.FinishSpeech,
            SttSilencePolicy.evaluate(heardSpeech = true, silenceElapsedMs = 1_600L, totalElapsedMs = 900L),
        )
        assertEquals(
            SttSilenceDecision.FinishSpeech,
            SttSilencePolicy.evaluate(heardSpeech = true, silenceElapsedMs = 100L, totalElapsedMs = 15_000L),
        )
    }

    @Test fun `finishStt releases non-live session and completes verification with transcript`() = runTest {
        val env = environment()
        val events = kotlinx.coroutines.flow.MutableSharedFlow<SpeechEvent>()
        var released = false
        val session = object : SpeechSession {
            override val events: Flow<SpeechEvent> = events
            override val live = false
            override fun release() { released = true }
            override fun cancel() {}
        }
        val probe = VoiceModelProbe(
            env,
            startStt = { session },
            synthesize = { _, _ -> TtsResponse(byteArrayOf(), "audio/wav") },
            connectRealtime = {},
        )
        val vm = viewModel(env, backgroundScope, StandardTestDispatcher(testScheduler), probe)
        vm.verifyStt(ref)
        runCurrent()
        events.emit(SpeechEvent.Level(0.2f))
        runCurrent()
        val listening = vm.probeState(ref) as VoiceProbeUi.Listening
        assertTrue(listening.canFinish)

        vm.finishStt(ref)
        assertTrue(released)
        events.emit(SpeechEvent.Final("hello mika"))
        runCurrent()
        assertEquals(VoiceProbeUi.Verified, vm.probeState(ref))
        val fp = vm.probeFingerprint(ref)!!
        assertEquals("hello mika", vm.transcripts.value[fp])
    }

    /** 非实时识别的录音会话:电平和结果由测试推送,记录被 release / cancel 了几次。 */
    private class RecordingSession : SpeechSession {
        val events_ = kotlinx.coroutines.flow.MutableSharedFlow<SpeechEvent>()
        override val events: Flow<SpeechEvent> = kotlinx.coroutines.flow.channelFlow {
            val collector = launch { events_.collect { send(it) } }
            cancelled.await()
            collector.cancel()
        }
        override val live = false
        val cancelled = kotlinx.coroutines.CompletableDeferred<Unit>()
        var releases = 0
        var cancels = 0
        override fun release() { releases++ }
        override fun cancel() { cancels++; cancelled.complete(Unit) }
    }

    @Test fun `tapping Test twice keeps the second recording stoppable when leaving the page`() = runTest {
        val env = environment()
        val sessions = mutableListOf<RecordingSession>()
        val probe = VoiceModelProbe(
            env,
            startStt = { RecordingSession().also { sessions += it } },
            synthesize = { _, _ -> TtsResponse(byteArrayOf(), "audio/wav") },
            connectRealtime = {},
        )
        val vm = viewModel(env, backgroundScope, StandardTestDispatcher(testScheduler), probe)
        vm.verifyStt(ref)
        runCurrent()
        vm.verifyStt(ref)
        runCurrent()
        assertEquals(2, sessions.size)
        assertEquals("first recording is cancelled at once", 1, sessions[0].cancels)
        assertTrue(vm.probeState(ref) is VoiceProbeUi.Running || vm.probeState(ref) is VoiceProbeUi.Listening)

        vm.stopAllProbes()
        runCurrent()
        assertEquals("leaving the page still releases the second recording", 1, sessions[1].cancels)
        assertEquals(VoiceProbeUi.Idle, vm.probeState(ref))
    }

    @Test fun `silent non-live recording times out even without level events`() = runTest {
        val env = environment()
        val session = RecordingSession()
        val probe = VoiceModelProbe(
            env,
            startStt = { session },
            synthesize = { _, _ -> TtsResponse(byteArrayOf(), "audio/wav") },
            connectRealtime = {},
        )
        val vm = viewModel(env, backgroundScope, StandardTestDispatcher(testScheduler), probe)
        vm.verifyStt(ref)
        runCurrent()
        advanceTimeBy(SttSilencePolicy.NO_SPEECH_TIMEOUT_MS + SttSilencePolicy.TICK_MS)
        runCurrent()
        val state = vm.probeState(ref)
        assertTrue("expected NoSpeechDetected, got $state", (state as? VoiceProbeUi.Failed)?.error is VoiceModelError.NoSpeechDetected)
        assertEquals(1, session.cancels)
    }

    @Test fun `pause after speech releases the recording once and later Done is ignored`() = runTest {
        val env = environment()
        val session = RecordingSession()
        val probe = VoiceModelProbe(
            env,
            startStt = { session },
            synthesize = { _, _ -> TtsResponse(byteArrayOf(), "audio/wav") },
            connectRealtime = {},
        )
        val vm = viewModel(env, backgroundScope, StandardTestDispatcher(testScheduler), probe)
        vm.verifyStt(ref)
        runCurrent()
        session.events_.emit(SpeechEvent.Level(0.3f))
        runCurrent()
        session.events_.emit(SpeechEvent.Level(0f))
        advanceTimeBy(SttSilencePolicy.SILENCE_AFTER_SPEECH_MS + 2 * SttSilencePolicy.TICK_MS)
        runCurrent()
        assertEquals(1, session.releases)
        val afterPause = vm.probeState(ref)
        assertTrue("expected converting, got $afterPause", (afterPause as? VoiceProbeUi.Listening)?.converting == true)
        vm.finishStt(ref)
        assertEquals(1, session.releases)
        advanceTimeBy(SttSilencePolicy.HARD_TIMEOUT_MS)
        runCurrent()
        assertEquals("a released recording is never cancelled by the timer", 0, session.cancels)
    }

    /**
     * 「保存并测试」在点按里同步开始测试:配置解析不出来(这里是借用的对话账号已经不在)时,开始测试这一步不能抛
     * (抛在点按里就是闪退),三种能力都照样开测,原因在后台报出来,显示成失败。
     */
    @Test fun `a probe whose account cannot be resolved fails on screen instead of throwing`() = runTest {
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.upsertService(VoiceService("provider:gone", "Gone", VoiceAccount.ExistingProvider("gone")))
        catalog.upsertModel(
            VoiceModel(
                "provider:gone", "m1", "M1",
                stt = SttBinding(SttProtocol.AudioTranscriptions), tts = TtsBinding(TtsProtocol.OpenAiSpeech),
            ),
        )
        val env = voiceTestEnvironment(catalog, FakeVoiceProviderAccountSource())
        val probe = VoiceModelProbe(
            env,
            startStt = { throw VoiceModelError.MissingAccount("gone") },
            synthesize = { _, _ -> throw VoiceModelError.MissingAccount("gone") },
            connectRealtime = { throw VoiceModelError.MissingAccount("gone") },
        )
        val vm = viewModel(env, backgroundScope, StandardTestDispatcher(testScheduler), probe)
        val stt = VoiceModelRef("provider:gone", "m1", VoiceCapability.STT)
        val tts = VoiceModelRef("provider:gone", "m1", VoiceCapability.TTS)
        vm.verifyStt(stt)
        runCurrent()
        assertTrue(vm.probeState(stt) is VoiceProbeUi.Failed)
        vm.verifyTts(tts, TtsRequest("hi"))
        runCurrent()
        assertTrue(vm.probeState(tts) is VoiceProbeUi.Failed)
        assertEquals(VoiceVerification.Unverified, env.catalog.verification(stt))
    }
}
