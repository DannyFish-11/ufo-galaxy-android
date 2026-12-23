package com.wangzan101.mika.voice.ui

import com.wangzan101.mika.voice.model.RealtimeBinding
import com.wangzan101.mika.voice.model.RealtimeProtocol
import com.wangzan101.mika.voice.model.SttBinding
import com.wangzan101.mika.voice.model.SttProtocol
import com.wangzan101.mika.voice.model.TtsBinding
import com.wangzan101.mika.voice.model.TtsProtocol
import com.wangzan101.mika.voice.model.VoiceModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 保存前只标出真正缺的那一项,不把其他字段一起报红。 */
class VoiceCatalogFormTest {
    private fun addForm(
        source: AccountSource = AccountSource.None,
        providerId: String = "",
        secretId: String = "",
        serviceName: String = "",
        modelId: String = "",
    ) = validateCatalogForm(null, source, providerId, secretId, serviceName, modelId)

    private val saved = VoiceModel(
        "local:s", "whisper-1", "Whisper",
        stt = SttBinding(SttProtocol.AudioTranscriptions),
        tts = TtsBinding(TtsProtocol.OpenAiSpeech),
        realtime = RealtimeBinding(RealtimeProtocol.VolcDuplex),
    )

    @Test fun `missing model id flags only the model id`() {
        val errors = addForm(serviceName = "Local Whisper")
        assertNull(errors.accountError)
        assertTrue(errors.modelIdMissing)
        assertTrue(errors.hasError)
    }

    @Test fun `missing account identifier flags the active source field`() {
        assertEquals(AccountFieldError.ProviderId, addForm(AccountSource.Existing, providerId = " ", modelId = "whisper-1").accountError)
        assertEquals(AccountFieldError.OwnedName, addForm(AccountSource.Owned, secretId = "", modelId = "whisper-1").accountError)
        assertEquals(AccountFieldError.ServiceName, addForm(AccountSource.None, serviceName = "", modelId = "whisper-1").accountError)
    }

    @Test fun `both account and model id missing are reported separately`() {
        val errors = addForm()
        assertEquals(AccountFieldError.ServiceName, errors.accountError)
        assertTrue(errors.modelIdMissing)
    }

    @Test fun `complete add form passes`() {
        val errors = addForm(AccountSource.Owned, secretId = "volc", modelId = "doubao-streaming")
        assertFalse(errors.hasError)
        assertNull(errors.accountError)
        assertFalse(errors.modelIdMissing)
    }

    @Test fun `editing requires no account or model id`() {
        val errors = validateCatalogForm(saved, AccountSource.None, "", "", "", "")
        assertFalse(errors.hasError)
        assertFalse(errors.modelIdMissing)
    }
}
