package com.wangzan101.mika.voice.cascade

import android.content.ContextWrapper
import com.wangzan101.mika.voice.model.MemoryVoiceCatalogBackend
import com.wangzan101.mika.voice.model.SttSelection
import com.wangzan101.mika.voice.model.VoiceCatalogStore
import com.wangzan101.mika.voice.model.adapters.testPackEntry
import com.wangzan101.mika.voice.model.voiceTestEnvironment
import com.wangzan101.mika.voice.ondevice.OnDeviceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.After
import org.junit.Test

class CascadeEngineListenTest {
    private val families = mapOf("sense" to "sense_voice", "whisper" to "whisper")

    init { OnDeviceCatalog.familyOf = { families[it] } }

    @After fun restore() { OnDeviceCatalog.familyOf = { null } }

    @Test fun callsNeverListenWithSlowOnDevicePacks() {
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.installVoicePack(testPackEntry("whisper"))
        val pack = OnDeviceCatalog.ref("whisper")
        catalog.setSttSelection(SttSelection.Model(pack))
        catalog.setPhoneVoice(engine = null, stt = pack, tts = null, ttsVoice = "")
        val engine = CascadeEngine(ContextWrapper(null), voiceTestEnvironment(catalog))

        // 逐字生成的语音包通话不用(出字太慢),和只用手机自带识别一样得到「没有听写模型」
        assertNull(engine.listenRef(CallUse.InApp))
        assertNull(engine.listenRef(CallUse.Phone))
        assertEquals(StandardBlocker.NoListenModel, engine.blocker(CallUse.InApp))
        assertEquals(StandardBlocker.NoListenModel, engine.blocker(CallUse.Phone))
    }

    @Test fun callsListenWithWholeSentencePacks() {
        // 一次出整句的语音包(SenseVoice 一族)通话能用:语音输入选它,或 AI 电话自己选它都行
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.installVoicePack(testPackEntry("sense"))
        val pack = OnDeviceCatalog.ref("sense")
        catalog.setSttSelection(SttSelection.Model(pack))
        val engine = CascadeEngine(ContextWrapper(null), voiceTestEnvironment(catalog))
        assertEquals(pack, engine.listenRef(CallUse.InApp))
        assertEquals(pack, engine.listenRef(CallUse.Phone))
        catalog.setPhoneVoice(engine = null, stt = pack, tts = null, ttsVoice = "")
        assertEquals(pack, engine.listenRef(CallUse.Phone))
    }
}
